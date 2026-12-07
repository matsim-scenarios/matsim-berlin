package org.matsim.run.atap;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.events.PersonEntersVehicleEvent;
import org.matsim.api.core.v01.events.PersonLeavesVehicleEvent;
import org.matsim.api.core.v01.events.TransitDriverStartsEvent;
import org.matsim.api.core.v01.events.handler.PersonEntersVehicleEventHandler;
import org.matsim.api.core.v01.events.handler.PersonLeavesVehicleEventHandler;
import org.matsim.api.core.v01.events.handler.TransitDriverStartsEventHandler;
import org.matsim.api.core.v01.population.Person;
import org.matsim.core.api.experimental.events.AgentWaitingForPtEvent;
import org.matsim.core.api.experimental.events.VehicleArrivesAtFacilityEvent;
import org.matsim.core.api.experimental.events.VehicleDepartsAtFacilityEvent;
import org.matsim.core.api.experimental.events.handler.AgentWaitingForPtEventHandler;
import org.matsim.core.api.experimental.events.handler.VehicleArrivesAtFacilityEventHandler;
import org.matsim.core.api.experimental.events.handler.VehicleDepartsAtFacilityEventHandler;
import org.matsim.core.controler.events.AfterMobsimEvent;
import org.matsim.core.controler.listener.AfterMobsimListener;
import org.matsim.pt.transitSchedule.api.TransitLine;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;
import org.matsim.vehicles.Vehicle;
import org.matsim.vehicles.VehicleCapacity;

import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The pt timetable as the mobsim realized it in the last iteration: every stop visit of every transit vehicle run
 * (arrival, departure), indexed by line and stop after the mobsim. The pt vehicles run on their own pt_ links, so this
 * timetable is the same every iteration up to boarding times (1 s per passenger where a vehicle is late). The nominal
 * schedule differs from it: vehicles reach stops about 30 s before the schedule's arrival (= departure) time and wait
 * there.
 * <p>
 * Vehicle capacity: recorded per stop visit are the load when the vehicle departs (passengers aboard after boarding and
 * alighting) and the latest time at which one of the passengers who boarded there had started to wait at the stop
 * (AgentWaitingForPtEvent); recorded per person are the rides of the last mobsim (vehicle run, boarding visit,
 * alighting visit, the second they got off). The mobsim boards waiting passengers in the order they came to the stop
 * while seats + standing room of the vehicle type are not taken. The emulated passenger, against the recorded state
 * with only themself changed: boards a visit that left with free capacity; boards a visit that left full if they were
 * aboard it at that departure in the recorded mobsim (their own place) or if they come to the stop before the last
 * passenger who boarded there (they would be ahead of that one in the queue); else waits for the next vehicle of the
 * line.
 * <p>
 * The mobsim lets the passengers of a vehicle off one after the other (a full regional train over many seconds), and at
 * a transfer to a full vehicle that order decides who gets in. So a passenger who rode that vehicle to that stop in the
 * recorded mobsim gets off at their recorded second; anyone else at the second of the last one who got off there (at the
 * back of the queue), or at arrival + 1 if nobody got off.
 */
@Singleton
public final class RealizedTransitTimetable implements TransitDriverStartsEventHandler, VehicleArrivesAtFacilityEventHandler,
	VehicleDepartsAtFacilityEventHandler, PersonEntersVehicleEventHandler, PersonLeavesVehicleEventHandler,
	AgentWaitingForPtEventHandler, AfterMobsimListener {

	private static final Logger log = LogManager.getLogger(RealizedTransitTimetable.class);

	// times[i] of a run: arrival, departure, scheduled departure, load at departure, latest wait start of a boarder,
	// latest second a passenger got off
	private static final int ARR = 0, DEP = 1, SCHED = 2, LOAD = 3, CUTOFF = 4, LASTLEAVE = 5;

	private static final class Run {
		final Id<TransitLine> line;
		final Id<Vehicle> vehicle;
		final Id<Person> driver;
		final int capacity;
		final List<Id<TransitStopFacility>> stops = new ArrayList<>();
		final List<double[]> times = new ArrayList<>();
		int load = 0;

		Run(Id<TransitLine> line, Id<Vehicle> vehicle, Id<Person> driver, int capacity) {
			this.line = line;
			this.vehicle = vehicle;
			this.driver = driver;
			this.capacity = capacity;
		}
	}

	/** A passenger's ride: aboard from the departure of visit board to the arrival at visit alight, off at second leave. */
	private static final class Ride {
		final Run run;
		final int board;
		int alight = Integer.MAX_VALUE;
		double leave = Double.NaN;

		Ride(Run run, int board) {
			this.run = run;
			this.board = board;
		}
	}

	private record Visit(double arr, double dep, double sched, Run run, int index) {
	}

	/** The visits of one line at one stop, sorted by departure, and the longest time a vehicle stood there. */
	private record StopVisits(Visit[] visits, double maxDwell) {
	}

	private final Scenario scenario;

	private Map<Id<Vehicle>, Run> current = new HashMap<>();
	private List<Run> runs = new ArrayList<>();
	private Map<Id<Person>, List<Ride>> rides = new HashMap<>();
	private Map<Id<Person>, Double> waitStart = new HashMap<>();
	private volatile Map<Id<TransitLine>, Map<Id<TransitStopFacility>, StopVisits>> index = null;
	private volatile Map<Id<Person>, List<Ride>> ridesIndex = Map.of();

	private final AtomicLong queries = new AtomicLong();
	private final AtomicLong noVehicle = new AtomicLong();
	private final AtomicLong fullVisitsSkipped = new AtomicLong();
	private final AtomicLong legsLaterVehicle = new AtomicLong();
	private final AtomicLong legsStrandedByCapacity = new AtomicLong();
	private final AtomicLong egressOwn = new AtomicLong();
	private final AtomicLong egressLast = new AtomicLong();
	private final AtomicLong egressLater = new AtomicLong();

	@Inject
	RealizedTransitTimetable(Scenario scenario) {
		this.scenario = scenario;
	}

	private int capacity(Id<Vehicle> vehicleId) {
		Vehicle v = scenario.getTransitVehicles().getVehicles().get(vehicleId);
		VehicleCapacity c = v == null ? null : v.getType().getCapacity();
		if (c == null)
			return Integer.MAX_VALUE;
		// as QVehicleImpl: seats + standing room, the driver not subtracted
		return c.getSeats() + (c.getStandingRoom() == null ? 0 : c.getStandingRoom());
	}

	@Override
	public void reset(int iteration) {
		// new objects, not clear(): the index and the rides of the last mobsim are in use by the replanning after this
		current = new HashMap<>();
		runs = new ArrayList<>();
		rides = new HashMap<>();
		waitStart = new HashMap<>();
	}

	@Override
	public void handleEvent(TransitDriverStartsEvent e) {
		Run r = new Run(e.getTransitLineId(), e.getVehicleId(), e.getDriverId(), capacity(e.getVehicleId()));
		current.put(e.getVehicleId(), r);
		runs.add(r);
	}

	@Override
	public void handleEvent(VehicleArrivesAtFacilityEvent e) {
		Run r = current.get(e.getVehicleId());
		if (r == null)
			return;
		r.stops.add(e.getFacilityId());
		r.times.add(new double[]{e.getTime(), Double.NaN, Double.NaN, Double.NaN, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY});
	}

	@Override
	public void handleEvent(VehicleDepartsAtFacilityEvent e) {
		Run r = current.get(e.getVehicleId());
		if (r == null || r.stops.isEmpty())
			return;
		int last = r.stops.size() - 1;
		if (r.stops.get(last).equals(e.getFacilityId())) {
			double[] t = r.times.get(last);
			t[DEP] = e.getTime();
			// the departure the vehicle waited for (delay: departure minus scheduled departure); boarding seconds come after it
			double sched = e.getTime() - e.getDelay();
			t[SCHED] = Double.isFinite(sched) ? Math.min(sched, e.getTime()) : e.getTime();
			t[LOAD] = r.load;
		}
	}

	@Override
	public void handleEvent(AgentWaitingForPtEvent e) {
		waitStart.put(e.getPersonId(), e.getTime());
	}

	@Override
	public void handleEvent(PersonEntersVehicleEvent e) {
		Run r = current.get(e.getVehicleId());
		if (r == null || e.getPersonId().equals(r.driver) || r.stops.isEmpty())
			return;
		r.load++;
		int idx = r.stops.size() - 1;
		rides.computeIfAbsent(e.getPersonId(), k -> new ArrayList<>(2)).add(new Ride(r, idx));
		Double w = waitStart.remove(e.getPersonId());
		double[] t = r.times.get(idx);
		t[CUTOFF] = Math.max(t[CUTOFF], w != null ? w : e.getTime());
	}

	@Override
	public void handleEvent(PersonLeavesVehicleEvent e) {
		Run r = current.get(e.getVehicleId());
		if (r == null || e.getPersonId().equals(r.driver))
			return;
		r.load--;
		if (r.stops.isEmpty())
			return;
		int idx = r.stops.size() - 1;
		double[] t = r.times.get(idx);
		t[LASTLEAVE] = Math.max(t[LASTLEAVE], e.getTime());
		List<Ride> l = rides.get(e.getPersonId());
		if (l != null)
			for (int i = l.size() - 1; i >= 0; i--)
				if (l.get(i).run == r && l.get(i).alight == Integer.MAX_VALUE) {
					l.get(i).alight = idx;
					l.get(i).leave = e.getTime();
					break;
				}
	}

	@Override
	public void notifyAfterMobsim(AfterMobsimEvent event) {
		Map<Id<TransitLine>, Map<Id<TransitStopFacility>, List<Visit>>> m = new HashMap<>();
		long visits = 0, full = 0;
		Map<Id<TransitLine>, Integer> fullByLine = new HashMap<>();
		for (Run r : runs)
			for (int i = 0; i < r.stops.size(); i++) {
				double[] t = r.times.get(i);
				if (Double.isNaN(t[DEP]))
					continue;
				m.computeIfAbsent(r.line, k -> new HashMap<>()).computeIfAbsent(r.stops.get(i), k -> new ArrayList<>()).add(new Visit(t[ARR], t[DEP], t[SCHED], r, i));
				visits++;
				if (t[LOAD] >= r.capacity) {
					full++;
					fullByLine.merge(r.line, 1, Integer::sum);
				}
			}
		Map<Id<TransitLine>, Map<Id<TransitStopFacility>, StopVisits>> idx = new HashMap<>();
		m.forEach((line, byStop) -> {
			Map<Id<TransitStopFacility>, StopVisits> s = new HashMap<>();
			byStop.forEach((stop, l) -> {
				Visit[] a = l.toArray(new Visit[0]);
				Arrays.sort(a, Comparator.comparingDouble(Visit::dep));
				double maxDwell = 0;
				for (Visit v : a)
					maxDwell = Math.max(maxDwell, v.dep - v.arr);
				s.put(stop, new StopVisits(a, maxDwell));
			});
			idx.put(line, s);
		});
		if (index != null)
			log.info("realized pt timetable, emulation since the last mobsim: {}", stats());
		queries.set(0);
		noVehicle.set(0);
		fullVisitsSkipped.set(0);
		legsLaterVehicle.set(0);
		legsStrandedByCapacity.set(0);
		egressOwn.set(0);
		egressLast.set(0);
		egressLater.set(0);
		ridesIndex = rides;
		index = idx;
		long nRides = rides.values().stream().mapToLong(List::size).sum();
		List<Map.Entry<Id<TransitLine>, Integer>> top = new ArrayList<>(fullByLine.entrySet());
		top.sort(Map.Entry.<Id<TransitLine>, Integer>comparingByValue().reversed());
		log.info("realized pt timetable of iteration {}: {} vehicle runs, {} lines, {} boardable stop visits; {} rides of {} persons; {} visits departed full (lines: {})",
			event.getIteration(), runs.size(), idx.size(), visits, nRides, rides.size(), full, top.subList(0, Math.min(8, top.size())));
	}

	public boolean isReady() {
		return index != null;
	}

	public String stats() {
		return "pt legs " + queries.get() + ", no vehicle (stuck) " + noVehicle.get()
			+ ", full visits passed over " + fullVisitsSkipped.get() + ", legs that passed over a full vehicle and took a later one "
			+ legsLaterVehicle.get() + ", legs with no vehicle after passing over a full one " + legsStrandedByCapacity.get()
			+ "; off the vehicle at the own recorded second " + egressOwn.get() + ", with the last one off (not aboard there) "
			+ egressLast.get() + " of which later than arrival + 1 " + egressLater.get();
	}

	/**
	 * The second the passenger (pt boardingAcceptance checkLineAndStop) who reaches the access stop at time_s gets off
	 * the vehicle at the egress stop; NaN if no vehicle of the line takes them there. Whole seconds: ceil(time_s). A
	 * vehicle opens its doors in the second it arrives at a stop if someone is waiting or leaving (passengers move the
	 * second after); a vehicle that arrived early waits and only looks for new passengers again at its scheduled
	 * departure. So the passenger boards a vehicle at arr + 1 if ceil(time_s) < arr, else at its scheduled departure + 1
	 * if ceil(time_s) < sched, else at its departure if ceil(time_s) < dep (the network is simulated before
	 * teleportation: a vehicle handling the stop in the passenger's arrival second does not see the passenger). Of the
	 * vehicles of the line that serve the egress stop later and that the passenger can get into, they board the one
	 * that handles the stop first (ties: lower vehicle index).
	 */
	public double arrival(Id<TransitLine> line, Id<TransitStopFacility> access, Id<TransitStopFacility> egress, double time_s, Id<Person> person) {
		queries.incrementAndGet();
		int[] skipped = new int[1];
		Visit v = find(line, access, egress, time_s, person, skipped);
		if (skipped[0] > 0) {
			fullVisitsSkipped.addAndGet(skipped[0]);
			if (v == null)
				legsStrandedByCapacity.incrementAndGet();
			else
				legsLaterVehicle.incrementAndGet();
		}
		if (v == null) {
			noVehicle.incrementAndGet();
			return Double.NaN;
		}
		return egressOff(v, egress, person);
	}

	/**
	 * The second the passenger gets off at the egress stop. Their own recorded second if they rode this vehicle to this
	 * stop in the recorded mobsim; else the second the last passenger got off there (they would be at the back of the
	 * queue); arrival + 1 if nobody got off there.
	 */
	private double egressOff(Visit v, Id<TransitStopFacility> egress, Id<Person> person) {
		Run r = v.run;
		for (int j = v.index + 1; j < r.stops.size(); j++)
			if (r.stops.get(j).equals(egress)) {
				List<Ride> l = ridesIndex.get(person);
				if (l != null)
					for (Ride ride : l)
						if (ride.run == r && ride.alight == j && !Double.isNaN(ride.leave)) {
							egressOwn.incrementAndGet();
							return ride.leave;
						}
				double[] t = r.times.get(j);
				if (Double.isFinite(t[LASTLEAVE]))
					egressLast.incrementAndGet();
				if (t[LASTLEAVE] > t[ARR] + 1) {
					egressLater.incrementAndGet();
					return t[LASTLEAVE];
				}
				return t[ARR] + 1;
			}
		return Double.NaN;
	}

	/** Whether the passenger coming to the stop at t (whole seconds) gets into visit v, against the recorded loads. */
	private boolean boardable(Visit v, Id<Person> person, double t) {
		double[] tm = v.run.times.get(v.index);
		if (!(tm[LOAD] >= v.run.capacity))
			return true;
		List<Ride> l = ridesIndex.get(person);
		if (l != null)
			for (Ride r : l)
				if (r.run == v.run && r.board <= v.index && v.index < r.alight)
					return true; // the passenger's own place in the recorded mobsim
		return t < tm[CUTOFF];
	}

	private Visit find(Id<TransitLine> line, Id<TransitStopFacility> access, Id<TransitStopFacility> egress, double time_s,
					   Id<Person> person, int[] skipped) {
		Map<Id<TransitStopFacility>, StopVisits> byStop = index.get(line);
		StopVisits sv = byStop == null ? null : byStop.get(access);
		if (sv == null)
			return null;
		Visit[] a = sv.visits();
		double t = Math.ceil(time_s);
		int lo = 0, hi = a.length;
		while (lo < hi) {
			int mid = (lo + hi) >>> 1;
			if (a[mid].dep <= t)
				lo = mid + 1;
			else
				hi = mid;
		}
		double bestBoard = Double.POSITIVE_INFINITY;
		Visit best = null;
		// A vehicle can be boarded at its arrival, long before its departure: routes whose first stop has a large arrival
		// offset put the vehicle there at that time, and it takes passengers for hours. Scan on while such a visit
		// (arr >= dep - maxDwell) could still be boarded earlier.
		for (int i = lo; i < a.length && a[i].dep - sv.maxDwell() <= bestBoard; i++) {
			Visit v = a[i];
			// a vehicle standing at the stop when the passenger comes looks for passengers again at its scheduled departure,
			// and the passenger enters the second after (the realized departure is later by the boarding seconds); that
			// decides a tie with a vehicle arriving in the same second
			double board = t < v.arr ? v.arr + 1 : (t < v.sched ? v.sched + 1 : v.dep);
			if (board > bestBoard)
				continue;
			// two vehicles handling the stop in the same second: the lower vehicle index takes the passenger, not the
			// earlier egress
			if (Double.isNaN(egressArrival(v.run, v.index, egress)) || (board == bestBoard && v.run.vehicle.index() > best.run.vehicle.index()))
				continue;
			if (!boardable(v, person, t)) {
				skipped[0]++;
				continue;
			}
			bestBoard = board;
			best = v;
		}
		return best;
	}

	private static double egressArrival(Run r, int from, Id<TransitStopFacility> egress) {
		for (int j = from + 1; j < r.stops.size(); j++)
			if (r.stops.get(j).equals(egress))
				return r.times.get(j)[ARR] + 1;
		return Double.NaN;
	}
}
