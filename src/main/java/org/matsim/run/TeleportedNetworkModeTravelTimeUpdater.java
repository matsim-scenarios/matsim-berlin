package org.matsim.run;

import com.google.inject.Inject;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.api.core.v01.population.PlanElement;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.groups.ControllerConfigGroup;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.controler.events.BeforeMobsimEvent;
import org.matsim.core.controler.listener.BeforeMobsimListener;
import org.matsim.core.population.algorithms.ParallelPersonAlgorithmUtils;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.core.router.util.TravelTime;
import org.matsim.dsim.DSimConfigGroup;
import org.matsim.vehicles.Vehicle;
import org.matsim.vehicles.VehicleUtils;
import org.matsim.vehicles.Vehicles;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Network modes that are not simulated on the network by the mobsim (e.g. ride, bike) are teleported with the travel
 * time stored in their route. That travel time is only computed when the leg is routed and becomes outdated afterwards.
 * <p>
 * Before each mobsim, this module recomputes the travel time of such legs in the selected plans along their existing
 * route, using the currently bound {@link TravelTime} of the mode (i.e. the travel times observed in the last iteration).
 * The link sequence is not changed, i.e. this is no re-route.
 * <p>
 * The computation mirrors {@code NetworkRoutingInclAccessEgressModule}: the departure link is not counted, all route links
 * are evaluated time-dependently, the arrival link is added with its free speed travel time (capped by the vehicle's maximum
 * velocity).
 */
public final class TeleportedNetworkModeTravelTimeUpdater extends AbstractModule {

	@Override
	public void install() {
		addControllerListenerBinding().to(Listener.class);
	}

	/**
	 * Returns the routed network modes which are not simulated on the network by the configured mobsim.
	 */
	static Set<String> getTeleportedNetworkModes(Config config) {
		Set<String> simulatedModes;
		if (ControllerConfigGroup.MobsimType.dsim.name().equals(config.controller().getMobsim())) {
			simulatedModes = ConfigUtils.addOrGetModule(config, DSimConfigGroup.class).getNetworkModes();
		} else if (ControllerConfigGroup.MobsimType.qsim.name().equals(config.controller().getMobsim())){
			simulatedModes = new HashSet<>(config.qsim().getMainModes());
		} else {
			throw new RuntimeException("Don't know how to handle MobsimType: " + config.controller().getMobsim());
		}

		Set<String> result = new HashSet<>(config.routing().getNetworkModes());
		result.removeAll(simulatedModes);
		return result;
	}

	/**
	 * Recomputes travel times of all legs in the plan whose mode is contained in {@code travelTimes}.
	 *
	 * @return number of legs that were skipped because their departure time is undefined
	 */
	static int updatePlan(Plan plan, Map<String, TravelTime> travelTimes, Network network, Vehicles vehicles) {
		int skipped = 0;
		for (PlanElement pe : plan.getPlanElements()) {
			if (!(pe instanceof Leg leg)) {
				continue;
			}
			TravelTime travelTime = travelTimes.get(leg.getMode());
			if (travelTime == null || !(leg.getRoute() instanceof NetworkRoute route)) {
				// mode not affected, or no network route (missing routes are created later by prepareForMobsim)
				continue;
			}
			if (leg.getDepartureTime().isUndefined()) {
				skipped++;
				continue;
			}
			updateLeg(leg, route, plan.getPerson(), travelTime, network, vehicles);
		}
		return skipped;
	}

	private static void updateLeg(Leg leg, NetworkRoute route, Person person, TravelTime travelTime, Network network, Vehicles vehicles) {
		if (route.getStartLinkId().equals(route.getEndLinkId())) {
			// same as the router: staying on the link takes no time
			route.setTravelTime(0);
			leg.setTravelTime(0);
			return;
		}

		Vehicle vehicle = vehicles.getVehicles().get(VehicleUtils.getVehicleId(person, leg.getMode()));

		double departureTime = leg.getDepartureTime().seconds();
		double time = departureTime;
		for (Id<Link> linkId : route.getLinkIds()) {
			time += travelTime.getLinkTravelTime(network.getLinks().get(linkId), time, person, vehicle);
		}
		double pathTravelTime = time - departureTime;

		Link toLink = network.getLinks().get(route.getEndLinkId());
		double maxSpeedOnToLink = vehicle == null ? toLink.getFreespeed() : Math.min(vehicle.getType().getMaximumVelocity(), toLink.getFreespeed());
		double travelTimeOnToLink = toLink.getLength() / maxSpeedOnToLink;

		// casts as in NetworkRoutingInclAccessEgressModule
		route.setTravelTime((int) (pathTravelTime + travelTimeOnToLink));
		leg.setTravelTime((int) pathTravelTime);
	}

	private static final class Listener implements BeforeMobsimListener {

		private static final Logger log = LogManager.getLogger(TeleportedNetworkModeTravelTimeUpdater.class);

		private final Scenario scenario;
		private final Map<String, TravelTime> travelTimes;

		@Inject
		Listener(Scenario scenario, Map<String, TravelTime> allTravelTimes) {
			this.scenario = scenario;
			this.travelTimes = new HashMap<>();

			for (String mode : getTeleportedNetworkModes(scenario.getConfig())) {
				TravelTime tt = allTravelTimes.get(mode);
				if (tt == null) {
					throw new IllegalStateException("No TravelTime bound for teleported network mode '" + mode + "'.");
				}
				this.travelTimes.put(mode, tt);
			}
			log.info("Travel times of teleported network modes {} will be updated before each mobsim.", travelTimes.keySet());
		}

		@Override
		public void notifyBeforeMobsim(BeforeMobsimEvent event) {
			if (travelTimes.isEmpty()) {
				return;
			}

			Network network = scenario.getNetwork();
			Vehicles vehicles = scenario.getVehicles();
			AtomicLong skipped = new AtomicLong();

			ParallelPersonAlgorithmUtils.run(scenario.getPopulation(), scenario.getConfig().global().getNumberOfThreads(), person -> {
				Plan plan = person.getSelectedPlan();
				if (plan != null) {
					skipped.addAndGet(updatePlan(plan, travelTimes, network, vehicles));
				}
			});

			if (skipped.get() > 0) {
				log.warn("Skipped {} legs of modes {} without departure time.", skipped.get(), travelTimes.keySet());
			}
		}
	}
}
