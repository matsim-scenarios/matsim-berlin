package org.matsim.prepare.choices;

import com.google.inject.Inject;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.Person;
import org.matsim.core.api.experimental.events.TeleportationArrivalEvent;
import org.matsim.pt.routes.TransitPassengerRoute;
import se.vti.emulation.emulators.OnlyDepartureArrivalLegEmulator;

/**
 * Experiment code, not in the tree (2026-11-19, experiment 2026-11-17-atap-smoke-v8pre-1pct). pt legs on the timetable
 * the qsim realized in the last mobsim (RealizedTransitTimetable): wait for the first vehicle of the routed line that the
 * qsim passenger would board, arrive when it reaches the egress stop. Same events as ATAP's teleported default (departure,
 * teleportation arrival with the route distance, arrival), only the arrival time differs. Without a timetable yet (before
 * the first mobsim) the leg is teleported on its route time as before.
 */
public class RealizedTransitLegEmulator extends OnlyDepartureArrivalLegEmulator {

	private static final java.util.Set<String> DEBUG = System.getProperty("realized.debug") == null ? java.util.Set.of()
		: java.util.Set.of(System.getProperty("realized.debug").split(","));
	private static final org.apache.logging.log4j.Logger log = org.apache.logging.log4j.LogManager.getLogger(RealizedTransitLegEmulator.class);

	static {
		System.out.println("realized.debug emulator persons " + DEBUG);
	}

	private final RealizedTransitTimetable timetable;

	@Inject
	public RealizedTransitLegEmulator(final Scenario scenario, final RealizedTransitTimetable timetable) {
		super(scenario);
		this.timetable = timetable;
	}

	@Override
	public double emulateBetweenDepartureAndArrivalAndReturnEndTime_s(final Leg leg, final Person person, double time_s) {
		if (!(leg.getRoute() instanceof TransitPassengerRoute r) || !timetable.isReady())
			return super.emulateBetweenDepartureAndArrivalAndReturnEndTime_s(leg, person, time_s);
		double arr = timetable.arrival(r.getLineId(), r.getAccessStopId(), r.getEgressStopId(), time_s, person.getId());
		if (DEBUG.contains(person.getId().toString()))
			System.out.println("realized.debug emulator " + person.getId() + " " + timetable.describe(r.getLineId(), r.getAccessStopId(), r.getEgressStopId(), time_s, person.getId()));
		if (Double.isNaN(arr))
			return this.maxEndTime_s + 1;
		this.eventsManager.processEvent(new TeleportationArrivalEvent(arr, person.getId(), leg.getRoute().getDistance(), leg.getMode()));
		return arr;
	}
}
