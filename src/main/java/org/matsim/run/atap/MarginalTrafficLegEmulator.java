package org.matsim.run.atap;

import com.google.inject.Inject;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.events.LinkEnterEvent;
import org.matsim.api.core.v01.events.LinkLeaveEvent;
import org.matsim.api.core.v01.events.PersonEntersVehicleEvent;
import org.matsim.api.core.v01.events.PersonLeavesVehicleEvent;
import org.matsim.api.core.v01.events.VehicleEntersTrafficEvent;
import org.matsim.api.core.v01.events.VehicleLeavesTrafficEvent;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.Person;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.vehicles.Vehicle;
import se.vti.emulation.emulators.NetworkLegEmulator;

import java.util.ArrayList;
import java.util.List;

/**
 * A network leg driven through the last mobsim's recorded traffic as one more vehicle ({@link MarginalTraffic}),
 * instead of through ATAP's binned link travel times. Before the first mobsim, when there is no recorded traffic yet,
 * it falls back to {@link NetworkLegEmulator}.
 */
public class MarginalTrafficLegEmulator extends NetworkLegEmulator {

	private final MarginalTraffic traffic;

	@Inject
	public MarginalTrafficLegEmulator(final Scenario scenario, final MarginalTraffic traffic) {
		super(scenario);
		this.traffic = traffic;
	}

	@Override
	public double emulateBetweenDepartureAndArrivalAndReturnEndTime_s(final Leg leg, final Person person, double time_s) {
		if (!traffic.isReady() || !(leg.getRoute() instanceof NetworkRoute nr))
			return super.emulateBetweenDepartureAndArrivalAndReturnEndTime_s(leg, person, time_s);

		// one vehicle per person and mode, so that a truck or freight leg leaves out its own traversals too
		double[] times = traffic.drive(nr, time_s, Id.createVehicleId(person.getId() + "_" + leg.getMode()));
		if (times.length == 0)
			return time_s;

		// the same event sequence as NetworkLegEmulator: scoring rebuilds the route and its distance from the link events
		Id<Vehicle> vid = Id.createVehicleId(person.getId());
		this.eventsManager.processEvent(new PersonEntersVehicleEvent(time_s, person.getId(), vid));
		this.eventsManager.processEvent(new VehicleEntersTrafficEvent(time_s, person.getId(), nr.getStartLinkId(), vid, leg.getMode(), 1.0));
		this.eventsManager.processEvent(new LinkLeaveEvent(times[0], vid, nr.getStartLinkId()));
		List<Id<Link>> seq = new ArrayList<>(nr.getLinkIds());
		seq.add(nr.getEndLinkId());
		for (int i = 0; i < seq.size(); i++) {
			this.eventsManager.processEvent(new LinkEnterEvent(times[i], vid, seq.get(i)));
			if (i < seq.size() - 1)
				this.eventsManager.processEvent(new LinkLeaveEvent(times[i + 1], vid, seq.get(i)));
		}
		double arrival = times[seq.size()];
		this.eventsManager.processEvent(new VehicleLeavesTrafficEvent(arrival, person.getId(), nr.getEndLinkId(), vid, leg.getMode(), 1.0));
		this.eventsManager.processEvent(new PersonLeavesVehicleEvent(arrival, person.getId(), vid));
		return arrival;
	}
}
