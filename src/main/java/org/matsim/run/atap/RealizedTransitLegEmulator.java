package org.matsim.run.atap;

import com.google.inject.Inject;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.Person;
import org.matsim.core.api.experimental.events.TeleportationArrivalEvent;
import org.matsim.pt.routes.TransitPassengerRoute;
import se.vti.emulation.emulators.OnlyDepartureArrivalLegEmulator;

/**
 * pt legs on the timetable the last mobsim realized ({@link RealizedTransitTimetable}): the passenger takes the vehicle
 * of the routed line that the mobsim would have them board, and arrives when they would get off at the egress stop.
 * Same events as ATAP's teleported default (departure, teleportation arrival with the route distance, arrival); only
 * the arrival time differs. Before the first mobsim, when there is no timetable yet, the leg is teleported on its route
 * time.
 */
public class RealizedTransitLegEmulator extends OnlyDepartureArrivalLegEmulator {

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
		if (Double.isNaN(arr))
			return this.maxEndTime_s + 1;
		this.eventsManager.processEvent(new TeleportationArrivalEvent(arr, person.getId(), leg.getRoute().getDistance(), leg.getMode()));
		return arr;
	}
}
