package org.matsim.prepare.choices;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.events.LinkEnterEvent;
import org.matsim.api.core.v01.events.LinkLeaveEvent;
import org.matsim.api.core.v01.events.PersonDepartureEvent;
import org.matsim.api.core.v01.events.VehicleEntersTrafficEvent;
import org.matsim.api.core.v01.events.VehicleLeavesTrafficEvent;
import org.matsim.api.core.v01.events.handler.LinkEnterEventHandler;
import org.matsim.api.core.v01.events.handler.LinkLeaveEventHandler;
import org.matsim.api.core.v01.events.handler.PersonDepartureEventHandler;
import org.matsim.api.core.v01.events.handler.VehicleEntersTrafficEventHandler;
import org.matsim.api.core.v01.events.handler.VehicleLeavesTrafficEventHandler;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Node;
import org.matsim.api.core.v01.population.Person;
import org.matsim.core.controler.events.AfterMobsimEvent;
import org.matsim.core.controler.listener.AfterMobsimListener;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.core.utils.io.IOUtils;
import org.matsim.vehicles.Vehicle;
import org.matsim.vehicles.VehicleType;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.*;

/**
 * Experiment code, not in the tree (2026-11-20, experiment 2026-11-20-atap-pre3-dsim-1pct). Marginal car traffic for
 * dsim (matsim 2027.0-PR5248): the last mobsim's link traversals of every vehicle, and a car leg driven through them as
 * one more vehicle (others stay put, the car's own traversals left out). The qsim version (experiment
 * 2026-11-17-atap-smoke-v8pre-1pct) followed QueueWithBuffer; this one follows dsim's SimLink / SimBuffer / FlowCapacity /
 * KinematicWavesStorageCapacity / ActiveNodes / DefaultWait2Link, where a 1 % vehicle is pce/flowCapFactor on unscaled
 * links. Per time step dsim runs activities, pt, then the network engine (nodes, waiting vehicles, links), then
 * teleportation. The rules, in the sim's units (pce scaled, capacities unscaled):
 * <ul>
 * <li>departure at d: into the start link's buffer at the first step t >= ceil(d) + 1 the buffer is free (VehicleEntersTraffic
 * is that time; from the data: always d + 1 when free, the car does not go through the queue, so it waits only for the
 * vehicles that entered the buffer before it was ready); queue on a link entered at t_in: earliest exit e = t_in + length / min(freespeed, vmax), into the buffer
 * at the first step t >= ceil(e) after all vehicles ahead in the queue (passing queue, ordered by e) have left it, and
 * after the buffer's outflow capacity allows: the buffer holds one 1 % car, and after the previous vehicle (pce p) left it
 * at x the capacity accumulates from x - 1 at capPerSec, so the next one enters at the first t with
 * (t - x + 2) capPerSec - p > 1e-10, i.e. leaves floor(x + p / capPerSec) or later;</li>
 * <li>from the buffer onto the next link at the first node step t >= buffer entry + 1 at which that link accepts (storage:
 * vehicles from their entry until they leave its queue, then their hole for length / 15 km/h, together below the
 * storage capacity; inflow capacity: lanes / 7.5 / (1 / 15 km/h + 1 / freespeed) per second, charged pce per entrant,
 * accumulated up to one second's worth, positive), or stuck: t > buffer entry + 30;</li>
 * <li>arrival: when it leaves the last link's queue, ceil(e) or after the vehicles ahead.</li>
 * </ul>
 * Others' buffer entries are not in the events: min(their link leave - 1, their outflow bound). Validation: {@link #BENCH}
 * (re-drives every recorded car leg from its departure, own traversals left out, against the recorded times).
 */
public final class MarginalTraffic implements LinkEnterEventHandler, LinkLeaveEventHandler, VehicleEntersTrafficEventHandler,
	VehicleLeavesTrafficEventHandler, PersonDepartureEventHandler, AfterMobsimListener {

	private static final Logger log = LogManager.getLogger(MarginalTraffic.class);
	private static final double VH = 15 / 3.6, STUCK = 30, EPS = 1e-10, SCAN = 7200;
	/** If set: at the end of the next mobsim, re-drive every recorded car leg and write PREFIX-legs.csv.gz, PREFIX-links.csv.gz. */
	public static volatile String BENCH = null;

	private static final class Trav {
		final Id<Vehicle> veh;
		final Id<Link> link;
		final double tIn;
		final boolean start;
		double tOut;
		boolean arrive;

		Trav(Id<Vehicle> veh, Id<Link> link, double tIn, boolean start) {
			this.veh = veh;
			this.link = link;
			this.tIn = tIn;
			this.start = start;
		}
	}

	/** A recorded car leg, for the bench. */
	private static final class RecLeg {
		Id<Vehicle> veh;
		double dep, enter;
		final List<Trav> travs = new ArrayList<>();
	}

	private static final class LinkData {
		Id<Link> id;
		double len, fs, cap, m, smax, lh;
		boolean split;
		// buffer users (traversals that left over the node) by key (start: buffer entry; else e), prefix best two
		// link leaves of distinct vehicles
		double[] a, b1e, b1p, b2e, b2p;
		Id<Vehicle>[] b1v;
		// buffer users by (estimated) buffer entry, prefix best two link leaves: what a departing car waits for
		double[] sa, s1e, s1p, s2e, s2p;
		Id<Vehicle>[] s1v;
		// queue users (entered over the node: traversing or arriving) by e, prefix best two queue exits
		double[] qa, c1, c2;
		Id<Vehicle>[] c1v;
		// entrants by entry time: pce, queue exit (estimated), inflow capacity after the entrant
		double[] ti, pce, qx, accAfter;
		Id<Vehicle>[] ev;
	}

	private final Scenario scenario;
	private final double scale;
	private final Map<Id<Vehicle>, Trav> open = new HashMap<>();
	private final List<Trav> done = new ArrayList<>();
	private final Map<Id<Person>, Double> lastDep = new HashMap<>();
	private final Map<Id<Vehicle>, RecLeg> openLegs = new HashMap<>();
	private final List<RecLeg> legs = new ArrayList<>();
	private volatile Map<Id<Link>, LinkData> index = null;
	private VehicleType carType = null;

	public MarginalTraffic(Scenario scenario) {
		this.scenario = scenario;
		this.scale = 1 / scenario.getConfig().qsim().getFlowCapFactor();
	}

	private static boolean skip(Id<Link> l) {
		return l.toString().startsWith("pt_");
	}

	@Override
	public void reset(int iteration) {
		open.clear();
		done.clear();
		lastDep.clear();
		openLegs.clear();
		legs.clear();
	}

	@Override
	public void handleEvent(PersonDepartureEvent e) {
		lastDep.put(e.getPersonId(), e.getTime());
	}

	@Override
	public void handleEvent(VehicleEntersTrafficEvent e) {
		if (skip(e.getLinkId()))
			return;
		Trav t = new Trav(e.getVehicleId(), e.getLinkId(), e.getTime(), true);
		open.put(e.getVehicleId(), t);
		if (BENCH != null && "car".equals(e.getNetworkMode())) {
			RecLeg l = new RecLeg();
			l.veh = e.getVehicleId();
			l.dep = lastDep.getOrDefault(e.getPersonId(), e.getTime());
			l.enter = e.getTime();
			l.travs.add(t);
			openLegs.put(e.getVehicleId(), l);
		}
	}

	@Override
	public void handleEvent(LinkEnterEvent e) {
		if (skip(e.getLinkId()))
			return;
		Trav t = new Trav(e.getVehicleId(), e.getLinkId(), e.getTime(), false);
		open.put(e.getVehicleId(), t);
		RecLeg l = openLegs.get(e.getVehicleId());
		if (l != null)
			l.travs.add(t);
	}

	@Override
	public void handleEvent(LinkLeaveEvent e) {
		Trav t = open.remove(e.getVehicleId());
		if (t != null && t.link.equals(e.getLinkId())) {
			t.tOut = e.getTime();
			done.add(t);
		}
	}

	@Override
	public void handleEvent(VehicleLeavesTrafficEvent e) {
		Trav t = open.remove(e.getVehicleId());
		if (t != null && t.link.equals(e.getLinkId())) {
			t.tOut = e.getTime();
			t.arrive = true;
			done.add(t);
		}
		RecLeg l = openLegs.remove(e.getVehicleId());
		if (l != null && t != null && l.travs.get(l.travs.size() - 1) == t)
			legs.add(l);
	}

	private VehicleType type(Id<Vehicle> v) {
		Vehicle veh = scenario.getVehicles().getVehicles().get(v);
		if (veh != null)
			return veh.getType();
		if (carType == null)
			carType = scenario.getVehicles().getVehicleTypes().get(Id.create("car", VehicleType.class));
		return carType;
	}

	/** Size in the sim's units (QVehicleImpl with pceScalingFactor 1 / flowCapFactor). */
	private double pce(Id<Vehicle> v) {
		VehicleType t = type(v);
		return (t == null ? 1.0 : t.getPcuEquivalents()) * scale;
	}

	private double speed(LinkData d, Id<Vehicle> v) {
		VehicleType t = type(v);
		return t == null ? d.fs : Math.min(d.fs, t.getMaximumVelocity());
	}

	private static double attr(Link l, String name, double dflt) {
		Object o = l.getAttributes().getAttribute(name);
		return o instanceof Number n ? n.doubleValue() : dflt;
	}

	private static Object part(Node n) {
		return n.getAttributes().getAttribute("partition");
	}

	private LinkData base(Link l) {
		LinkData d = new LinkData();
		d.id = l.getId();
		d.len = l.getLength();
		d.fs = l.getFreespeed();
		d.cap = l.getFlowCapacityPerSec();
		double ecs = scenario.getNetwork().getEffectiveCellSize();
		d.m = attr(l, "maxInflowUsedInQsim", l.getNumberOfLanes() / ecs / (1 / VH + 1 / l.getFreespeed()));
		double simple = Math.max(l.getLength() * l.getNumberOfLanes() / ecs, Math.max(d.cap, l.getLength() / l.getFreespeed() * d.cap));
		double holes = l.getLength() * d.cap * (l.getFreespeed() + VH) / l.getFreespeed() / VH;
		d.smax = attr(l, "storageCapacityUsedInQsim", Math.max(simple, holes));
		d.lh = l.getLength() / VH;
		Object pf = part(l.getFromNode()), pt = part(l.getToNode());
		d.split = pf != null && !pf.equals(pt);
		return d;
	}

	@SuppressWarnings("unchecked")
	@Override
	public void notifyAfterMobsim(AfterMobsimEvent event) {
		Map<Id<Link>, List<Trav>> by = new HashMap<>();
		for (Trav t : done)
			by.computeIfAbsent(t.link, k -> new ArrayList<>()).add(t);
		Map<Id<Link>, LinkData> idx = new HashMap<>();
		for (Map.Entry<Id<Link>, List<Trav>> en : by.entrySet()) {
			Link l = scenario.getNetwork().getLinks().get(en.getKey());
			if (l == null)
				continue;
			LinkData d = base(l);
			idx.put(en.getKey(), d);
			// buffer users
			List<Trav> ex = new ArrayList<>();
			for (Trav t : en.getValue())
				if (!t.arrive)
					ex.add(t);
			ex.sort(Comparator.comparingDouble((Trav t) -> key(d, t)).thenComparingDouble(t -> t.tOut));
			int n = ex.size();
			d.a = new double[n]; d.b1e = new double[n]; d.b1p = new double[n]; d.b2e = new double[n]; d.b2p = new double[n];
			d.b1v = new Id[n];
			double c1e = Double.NEGATIVE_INFINITY, c2e = Double.NEGATIVE_INFINITY, c1p = 1, c2p = 1;
			Id<Vehicle> c1v = null;
			for (int k = 0; k < n; k++) {
				Trav t = ex.get(k);
				d.a[k] = key(d, t);
				double p = pce(t.veh);
				if (t.tOut > c1e) {
					if (!t.veh.equals(c1v)) {
						c2e = c1e;
						c2p = c1p;
					}
					c1e = t.tOut;
					c1p = p;
					c1v = t.veh;
				} else if (!t.veh.equals(c1v) && t.tOut > c2e) {
					c2e = t.tOut;
					c2p = p;
				}
				d.b1e[k] = c1e; d.b1p[k] = c1p; d.b1v[k] = c1v; d.b2e[k] = c2e; d.b2p[k] = c2p;
			}
			// queue users and their queue exits: arrivals at their arrival, the others at min(leave - 1, outflow bound)
			List<Trav> in = new ArrayList<>();
			for (Trav t : en.getValue())
				if (!t.start)
					in.add(t);
			Map<Trav, Double> qexit = new IdentityHashMap<>();
			for (Trav t : in)
				qexit.put(t, t.arrive ? t.tOut : Math.min(t.tOut - 1, bufferEntry(d, key(d, t), Math.ceil(key(d, t)), t.veh)));
			List<Trav> byE = new ArrayList<>(in);
			byE.sort(Comparator.comparingDouble((Trav t) -> key(d, t)));
			int nq = byE.size();
			d.qa = new double[nq]; d.c1 = new double[nq]; d.c2 = new double[nq];
			d.c1v = new Id[nq];
			double q1 = Double.NEGATIVE_INFINITY, q2 = Double.NEGATIVE_INFINITY;
			Id<Vehicle> q1v = null;
			for (int k = 0; k < nq; k++) {
				Trav t = byE.get(k);
				d.qa[k] = key(d, t);
				double r = qexit.get(t);
				if (r > q1) {
					if (!t.veh.equals(q1v))
						q2 = q1;
					q1 = r;
					q1v = t.veh;
				} else if (!t.veh.equals(q1v) && r > q2) {
					q2 = r;
				}
				d.c1[k] = q1; d.c1v[k] = q1v; d.c2[k] = q2;
			}
			// buffer users by buffer entry (starters: entering traffic; the others: their estimated queue exit)
			List<Trav> bs = new ArrayList<>(ex);
			Map<Trav, Double> qe = new IdentityHashMap<>();
			for (Trav t : bs)
				qe.put(t, t.start ? t.tIn : qexit.get(t));
			bs.sort(Comparator.comparingDouble((Trav t) -> qe.get(t)).thenComparingDouble(t -> t.tOut));
			int ns = bs.size();
			d.sa = new double[ns]; d.s1e = new double[ns]; d.s1p = new double[ns]; d.s2e = new double[ns]; d.s2p = new double[ns];
			d.s1v = new Id[ns];
			double s1e = Double.NEGATIVE_INFINITY, s2e = Double.NEGATIVE_INFINITY, s1p = 1, s2p = 1;
			Id<Vehicle> s1v = null;
			for (int k = 0; k < ns; k++) {
				Trav t = bs.get(k);
				d.sa[k] = qe.get(t);
				double p = pce(t.veh);
				if (t.tOut > s1e) {
					if (!t.veh.equals(s1v)) {
						s2e = s1e;
						s2p = s1p;
					}
					s1e = t.tOut;
					s1p = p;
					s1v = t.veh;
				} else if (!t.veh.equals(s1v) && t.tOut > s2e) {
					s2e = t.tOut;
					s2p = p;
				}
				d.s1e[k] = s1e; d.s1p[k] = s1p; d.s1v[k] = s1v; d.s2e[k] = s2e; d.s2p[k] = s2p;
			}
			// entrants, with the inflow capacity replayed (FlowCapacity: starts full at 0, accumulates up to its max)
			in.sort(Comparator.comparingDouble(t -> t.tIn));
			int m = in.size();
			d.ti = new double[m]; d.pce = new double[m]; d.qx = new double[m]; d.accAfter = new double[m];
			d.ev = new Id[m];
			double acc = d.m, tl = 0;
			for (int k = 0; k < m; k++) {
				Trav t = in.get(k);
				d.ti[k] = t.tIn;
				d.pce[k] = pce(t.veh);
				d.ev[k] = t.veh;
				d.qx[k] = qexit.get(t);
				if (t.tIn > tl)
					acc = Math.min(acc + (t.tIn - tl) * d.m, d.m);
				tl = Math.max(tl, t.tIn);
				acc -= d.pce[k];
				d.accAfter[k] = acc;
			}
		}
		index = idx;
		log.info("marginal traffic (dsim rules): {} traversals on {} links", done.size(), idx.size());
		if (BENCH != null) {
			bench(BENCH);
			BENCH = null;
		}
	}

	/** Queue key: a starting vehicle's buffer entry, otherwise its earliest exit. */
	private double key(LinkData d, Trav t) {
		return t.start ? t.tIn : t.tIn + d.len / speed(d, t.veh);
	}

	public boolean isReady() {
		return index != null;
	}

	private LinkData data(Id<Link> id) {
		LinkData d = index.get(id);
		if (d == null) {
			d = base(scenario.getNetwork().getLinks().get(id));
			d.a = new double[0];
			d.sa = new double[0];
			d.qa = new double[0];
			d.ti = new double[0];
		}
		return d;
	}

	/** Buffer entry for a vehicle with queue key a, at the earliest at lo: after the latest buffer user ahead of it left
	 * and the outflow capacity recharged. */
	private static double bufferEntry(LinkData d, double a, double lo, Id<Vehicle> own) {
		int k = upper(d.a, a) - 1;
		if (k < 0)
			return lo;
		double x, p;
		if (!own.equals(d.b1v[k])) {
			x = d.b1e[k];
			p = d.b1p[k];
		} else {
			x = d.b2e[k];
			p = d.b2p[k];
		}
		if (x == Double.NEGATIVE_INFINITY)
			return lo;
		return Math.max(lo, afterPop(d, x, p));
	}

	/** First step a vehicle can enter the buffer after one of size p left it at x. */
	private static double afterPop(LinkData d, double x, double p) {
		double t = Math.max(x, Math.floor(x - 3 + p / d.cap));
		while ((t - x + 2) * d.cap - p <= EPS)
			t++;
		return t;
	}

	/** Buffer entry of a departing car ready at t0 (it bypasses the queue): after the buffer users that entered it by t0. */
	private static double bufferEntryStart(LinkData d, double t0, Id<Vehicle> own) {
		int k = upper(d.sa, t0) - 1;
		if (k < 0)
			return t0;
		double x, p;
		if (!own.equals(d.s1v[k])) {
			x = d.s1e[k];
			p = d.s1p[k];
		} else {
			x = d.s2e[k];
			p = d.s2p[k];
		}
		if (x == Double.NEGATIVE_INFINITY)
			return t0;
		return Math.max(t0, afterPop(d, x, p));
	}

	/** Not before the vehicles ahead in the queue (earliest exit not after a) have left it. */
	private static double queueOrder(LinkData d, double a, Id<Vehicle> own) {
		int k = upper(d.qa, a) - 1;
		if (k < 0)
			return Double.NEGATIVE_INFINITY;
		return own.equals(d.c1v[k]) ? d.c2[k] : d.c1[k];
	}

	/** First index with x[i] > v. */
	private static int upper(double[] x, double v) {
		int lo = 0, hi = x.length;
		while (lo < hi) {
			int mid = (lo + hi) >>> 1;
			if (x[mid] <= v)
				lo = mid + 1;
			else
				hi = mid;
		}
		return lo;
	}

	/** First index with x[i] >= v. */
	private static int lower(double[] x, double v) {
		int lo = 0, hi = x.length;
		while (lo < hi) {
			int mid = (lo + hi) >>> 1;
			if (x[mid] < v)
				lo = mid + 1;
			else
				hi = mid;
		}
		return lo;
	}

	/** Whether link d takes a vehicle of size p at node step t (entrants before t only, own left out). 0 yes, 1 storage, 2 inflow. */
	private static int refuses(LinkData d, double p, double t, Id<Vehicle> own) {
		int k = lower(d.ti, t) - 1;
		double occ = 0;
		for (int j = k; j >= 0 && d.ti[j] > t - SCAN; j--)
			if (!own.equals(d.ev[j]) && d.qx[j] + d.lh > t)
				occ += d.pce[j];
		if (!(occ < d.smax))
			return 1;
		int j = k;
		while (j >= 0 && own.equals(d.ev[j]))
			j--;
		if (j < 0)
			return 0;
		double acc = Math.min(d.accAfter[j] + (t - d.ti[j]) * d.m, d.m);
		return acc > EPS ? 0 : 2;
	}

	/** Node step at which a vehicle that entered the buffer at q gets onto next (and why: 0 free, 1 storage, 2 inflow, 3 stuck). */
	private double[] leave(double q, LinkData next, double p, Id<Vehicle> own) {
		int why = 0;
		for (double t = q + 1; t <= q + STUCK; t++) {
			int r = refuses(next, p, t, own);
			if (r == 0)
				return new double[]{t, why};
			why = r;
		}
		return new double[]{q + STUCK + 1, 3};
	}

	/**
	 * A car leg on route r departing at dep, driven as one more vehicle (own: the person's car, left out of the record).
	 * Returns the entry times into the route's links (link ids, then the end link) followed by the arrival; an empty
	 * array for a leg that starts and ends on the same link.
	 */
	public double[] drive(NetworkRoute r, double dep, Id<Vehicle> own) {
		if (r.getStartLinkId().equals(r.getEndLinkId()))
			return new double[0];
		List<Id<Link>> seq = new ArrayList<>();
		seq.add(r.getStartLinkId());
		seq.addAll(r.getLinkIds());
		seq.add(r.getEndLinkId());
		double[][] res = driveSeq(seq, dep, own, null);
		double[] out = new double[seq.size()];
		for (int i = 1; i < seq.size(); i++)
			out[i - 1] = res[i][0];
		out[seq.size() - 1] = res[seq.size()][0];
		return out;
	}

	/**
	 * seq = start link, the links, end link. Result row 0: buffer entry on the start link; row i (1..n-1): entry into
	 * seq[i], with the reason it waited at the end of seq[i - 1]; row n: arrival. With recIn (recorded entry times per
	 * row) each link is driven from its recorded entry instead (link bench); rows then carry the queue exit too.
	 */
	private double[][] driveSeq(List<Id<Link>> seq, double dep, Id<Vehicle> own, double[] recIn) {
		int n = seq.size();
		double[][] out = new double[n + 1][];
		double p = pce(own);
		LinkData d = data(seq.get(0));
		double q = bufferEntryStart(d, Math.ceil(dep) + 1, own);
		out[0] = new double[]{q, 0, q};
		for (int i = 1; i < n; i++) {
			LinkData next = data(seq.get(i));
			double[] lv = leave(q, next, p, own);
			double tIn = lv[0];
			out[i] = new double[]{tIn, lv[1], q};
			if (recIn != null)
				tIn = recIn[i];
			double e = tIn + next.len / speed(next, own);
			double lo = Math.max(Math.ceil(e), queueOrder(next, e, own));
			if (i < n - 1)
				q = bufferEntry(next, e, lo, own);
			else
				out[n] = new double[]{lo, 0, lo};
		}
		return out;
	}

	private void bench(String prefix) {
		long nl = 0, exactArr = 0, exactLinks = 0, linksTot = 0;
		double sumErr = 0, sumAbs = 0;
		long[] whyN = new long[4], whyExact = new long[4];
		try (BufferedWriter wl = IOUtils.getBufferedWriter(prefix + "-legs.csv.gz");
			 BufferedWriter wk = IOUtils.getBufferedWriter(prefix + "-links.csv.gz")) {
			wl.write("veh,dep,enter_rec,enter_pred,arr_rec,arr_pred,n_links\n");
			wk.write("veh,link,i,last,split,t_in,t_out_rec,t_out_pred,why,q_pred,len,fs,cap,m,smax\n");
			for (RecLeg l : legs) {
				int n = l.travs.size();
				if (n < 2)
					continue;
				List<Id<Link>> seq = new ArrayList<>(n);
				double[] recIn = new double[n];
				for (int i = 0; i < n; i++) {
					seq.add(l.travs.get(i).link);
					recIn[i] = l.travs.get(i).tIn;
				}
				double[][] chained = driveSeq(seq, l.dep, l.veh, null);
				double[][] local = driveSeq(seq, l.dep, l.veh, recIn);
				double arrRec = l.travs.get(n - 1).tOut, arrPred = chained[n][0];
				nl++;
				if (arrPred == arrRec)
					exactArr++;
				sumErr += arrPred - arrRec;
				sumAbs += Math.abs(arrPred - arrRec);
				wl.write(l.veh + "," + l.dep + "," + l.enter + "," + chained[0][0] + "," + arrRec + "," + arrPred + "," + n + "\n");
				boolean sample = (l.veh.hashCode() & 15) == 0;
				for (int i = 0; i < n; i++) {
					Trav t = l.travs.get(i);
					// local prediction of this link's exit: row i + 1 (entry into the next link, or the arrival)
					double pred = local[i + 1][0];
					int why = (int) (i + 1 < n ? local[i + 1][1] : 0);
					linksTot++;
					whyN[why]++;
					if (pred == t.tOut) {
						exactLinks++;
						whyExact[why]++;
					}
					if (sample) {
						LinkData d = data(t.link);
						wk.write(l.veh + "," + t.link + "," + i + "," + (i == n - 1 ? 1 : 0) + "," + (d.split ? 1 : 0) + "," + t.tIn + ","
							+ t.tOut + "," + pred + "," + why + "," + local[i + 1][2] + "," + d.len + "," + d.fs + "," + d.cap + "," + d.m + "," + d.smax + "\n");
					}
				}
			}
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
		log.info("marginal bench: {} car legs, arrival exact {} ({}), mean error {} s, mean abs {} s; link exits exact {} of {} ({}); "
				+ "by reason free/storage/inflow/stuck n {} exact {}", nl, exactArr, (double) exactArr / nl, sumErr / nl, sumAbs / nl,
			exactLinks, linksTot, (double) exactLinks / linksTot, Arrays.toString(whyN), Arrays.toString(whyExact));
	}
}
