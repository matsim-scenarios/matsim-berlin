package org.matsim.prepare.choices;

import com.google.inject.Inject;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.events.LinkEnterEvent;
import org.matsim.api.core.v01.events.LinkLeaveEvent;
import org.matsim.api.core.v01.events.PersonEntersVehicleEvent;
import org.matsim.api.core.v01.events.PersonLeavesVehicleEvent;
import org.matsim.api.core.v01.events.VehicleEntersTrafficEvent;
import org.matsim.api.core.v01.events.VehicleLeavesTrafficEvent;
import org.matsim.api.core.v01.network.Link;
import org.matsim.vehicles.Vehicle;
import java.util.ArrayList;
import java.util.List;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.Person;
import org.matsim.core.population.routes.NetworkRoute;
import se.vti.emulation.emulators.NetworkLegEmulator;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/**
 * Experiment code, not in the tree (2026-11-19, candidate bench, experiment 2026-11-17-atap-smoke-v8pre-1pct). ATAP's
 * NetworkLegEmulator plus an optional statistical correction on the car legs in NEW_LEGS (legs not driven in the last
 * mobsim): arrival later by CORR[0] s + CORR[1] x the emulated leg time. CORR null: plain NetworkLegEmulator. Both are
 * set by CandidateBench between emulation passes (not while one runs).
 */
public class BenchNetworkLegEmulator extends NetworkLegEmulator {

	public static volatile double[] CORR = null;
	/** If set: car legs driven through the last mobsim's traffic (MarginalTraffic) instead of the bins. */
	public static volatile MarginalTraffic MARGINAL = null;
	public static final Set<Leg> NEW_LEGS = Collections.newSetFromMap(new IdentityHashMap<>());

	@Inject
	public BenchNetworkLegEmulator(final Scenario scenario) {
		super(scenario);
	}

	@Override
	public double emulateBetweenDepartureAndArrivalAndReturnEndTime_s(final Leg leg, final Person person, double time_s) {
		final double t0 = time_s;
		final MarginalTraffic mt = MARGINAL;
		double t1;
		if (mt != null && mt.isReady() && leg.getRoute() instanceof NetworkRoute nr) {
			// same event sequence as NetworkLegEmulator (scoring rebuilds the route and its distance from link events)
			// 2026-11-20 (pre-3 dsim): own vehicle person_MODE, so that truck and freight legs leave out their own traversals too
			double[] times = mt.drive(nr, t0, Id.createVehicleId(person.getId() + "_" + leg.getMode()));
			if (times.length == 0) {
				t1 = t0;
			} else {
				Id<Vehicle> vid = Id.createVehicleId(person.getId());
				this.eventsManager.processEvent(new PersonEntersVehicleEvent(t0, person.getId(), vid));
				this.eventsManager.processEvent(new VehicleEntersTrafficEvent(t0, person.getId(), nr.getStartLinkId(), vid, leg.getMode(), 1.0));
				this.eventsManager.processEvent(new LinkLeaveEvent(times[0], vid, nr.getStartLinkId()));
				List<Id<Link>> seq = new ArrayList<>(nr.getLinkIds());
				seq.add(nr.getEndLinkId());
				for (int i = 0; i < seq.size(); i++) {
					this.eventsManager.processEvent(new LinkEnterEvent(times[i], vid, seq.get(i)));
					if (i < seq.size() - 1)
						this.eventsManager.processEvent(new LinkLeaveEvent(times[i + 1], vid, seq.get(i)));
				}
				t1 = times[seq.size()];
				this.eventsManager.processEvent(new VehicleLeavesTrafficEvent(t1, person.getId(), nr.getEndLinkId(), vid, leg.getMode(), 1.0));
				this.eventsManager.processEvent(new PersonLeavesVehicleEvent(t1, person.getId(), vid));
			}
		} else
			t1 = super.emulateBetweenDepartureAndArrivalAndReturnEndTime_s(leg, person, time_s);
		final double[] c = CORR;
		if (c != null && NEW_LEGS.contains(leg)) {
			NetworkRoute r = (NetworkRoute) leg.getRoute();
			if (!r.getStartLinkId().equals(r.getEndLinkId()))
				t1 += c[0] + c[1] * (t1 - t0);
		}
		return t1;
	}
}
