package org.matsim.run;

import com.google.inject.Inject;
import com.google.inject.Provider;
import com.google.inject.Singleton;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.events.PersonStuckEvent;
import org.matsim.api.core.v01.events.handler.PersonStuckEventHandler;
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
import org.matsim.core.controler.OutputDirectoryHierarchy;
import org.matsim.core.controler.events.ReplanningEvent;
import org.matsim.core.controler.listener.ReplanningListener;
import org.matsim.core.population.algorithms.ParallelPersonAlgorithmUtils;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.core.router.util.TravelTime;
import org.matsim.core.utils.io.IOUtils;
import org.matsim.dsim.DSimConfigGroup;
import org.matsim.vehicles.Vehicle;
import org.matsim.vehicles.VehicleUtils;
import org.matsim.vehicles.Vehicles;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.atomic.DoubleAdder;
import java.util.concurrent.atomic.LongAdder;

/**
 * Network modes that are not simulated on the network by the mobsim (e.g. ride, bike) are teleported with the travel
 * time stored in their route. That travel time is only computed when the leg is routed and becomes outdated afterwards.
 * <p>
 * After replanning, this module recomputes the travel time of such legs in the <b>selected</b> plan of every person along
 * its existing route, using the currently bound {@link TravelTime} of the mode, i.e. the travel times observed in the
 * previous iteration. The link sequence is not changed, i.e. this is no re-route.
 * <ul>
 *     <li>It runs as a {@link ReplanningListener}. {@code ControllerListenerManagerImpl} notifies all core listeners
 *     before all other listeners, priorities only order within each group. {@code PlansReplanningImpl} (strategies and
 *     plan selection) is a core listener (registered in {@code NewControler}), hence this listener always runs after the
 *     actual replanning, i.e. after plan selection and after time mutation. The low priority additionally places it
 *     after other non-core replanning listeners.</li>
 *     <li>It must run before {@code EventsHandlingImpl} resets all event handlers in the before-mobsim step, since that
 *     also clears the observed travel times. Replanning precedes before-mobsim; a {@link ResetGuard} fails fast if the
 *     travel time data has been reset anyway.</li>
 *     <li>No update happens in the first iteration since there is no replanning (and no observed travel times).</li>
 * </ul>
 * The computation mirrors {@code NetworkRoutingInclAccessEgressModule}: the departure link is not counted, all route links
 * are evaluated time-dependently, the arrival link is added with its free speed travel time (capped by the vehicle's maximum
 * velocity).
 * <p>
 * Per iteration, the ratios of new to old and of new to free speed travel times are logged and written to
 * {@value #CSV_FILE}. A ratio to free speed of about 1.0 despite congestion indicates that empty travel time data was used.
 */
public final class TeleportedNetworkModeTravelTimeUpdater extends AbstractModule {

	static final String CSV_FILE = "teleportedNetworkModeTravelTimes.csv";

	@Override
	public void install() {
		bind(ResetGuard.class).in(Singleton.class);
		addEventHandlerBinding().to(ResetGuard.class);
		// singleton: the listener keeps state across iterations (csv header)
		bind(Listener.class).in(Singleton.class);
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
	 * Thread-safe aggregate of the updates of one mode.
	 */
	static final class ModeStats {
		final LongAdder legs = new LongAdder();
		final LongAdder skipped = new LongAdder();
		/** sum of old route travel times, only legs with a defined old travel time */
		final DoubleAdder oldTime = new DoubleAdder();
		/** sum of new route travel times of the legs counted in {@link #oldTime} */
		final DoubleAdder newTimeWithOld = new DoubleAdder();
		final DoubleAdder newTime = new DoubleAdder();
		final DoubleAdder freespeedTime = new DoubleAdder();

		double ratioNewToOld() {
			return newTimeWithOld.sum() / oldTime.sum();
		}

		double ratioNewToFreespeed() {
			return newTime.sum() / freespeedTime.sum();
		}
	}

	/**
	 * Recomputes travel times of all legs in the plan whose mode is contained in {@code travelTimes}.
	 * Results are added to {@code stats}, which must contain an entry for every mode in {@code travelTimes}.
	 */
	static void updatePlan(Plan plan, Map<String, TravelTime> travelTimes, Network network, Vehicles vehicles, Map<String, ModeStats> stats) {
		for (PlanElement pe : plan.getPlanElements()) {
			if (!(pe instanceof Leg leg)) {
				continue;
			}
			TravelTime travelTime = travelTimes.get(leg.getMode());
			if (travelTime == null || !(leg.getRoute() instanceof NetworkRoute route)) {
				// mode not affected, or no network route (missing routes are created later by prepareForMobsim)
				continue;
			}
			ModeStats modeStats = stats.get(leg.getMode());
			if (leg.getDepartureTime().isUndefined()) {
				modeStats.skipped.increment();
				continue;
			}
			updateLeg(leg, route, plan.getPerson(), travelTime, network, vehicles, modeStats);
		}
	}

	private static void updateLeg(Leg leg, NetworkRoute route, Person person, TravelTime travelTime, Network network, Vehicles vehicles,
								  ModeStats stats) {
		if (route.getStartLinkId().equals(route.getEndLinkId())) {
			// same as the router: staying on the link takes no time
			route.setTravelTime(0);
			leg.setTravelTime(0);
			return;
		}

		Vehicle vehicle = vehicles.getVehicles().get(VehicleUtils.getVehicleId(person, leg.getMode()));
		double maxVelocity = vehicle == null ? Double.POSITIVE_INFINITY : vehicle.getType().getMaximumVelocity();

		double departureTime = leg.getDepartureTime().seconds();
		double time = departureTime;
		double freespeedTime = 0;
		for (Id<Link> linkId : route.getLinkIds()) {
			Link link = network.getLinks().get(linkId);
			time += travelTime.getLinkTravelTime(link, time, person, vehicle);
			freespeedTime += link.getLength() / Math.min(maxVelocity, link.getFreespeed());
		}
		double pathTravelTime = time - departureTime;

		Link toLink = network.getLinks().get(route.getEndLinkId());
		double travelTimeOnToLink = toLink.getLength() / Math.min(maxVelocity, toLink.getFreespeed());
		freespeedTime += travelTimeOnToLink;

		// casts as in NetworkRoutingInclAccessEgressModule
		int newTravelTime = (int) (pathTravelTime + travelTimeOnToLink);

		stats.legs.increment();
		stats.newTime.add(newTravelTime);
		stats.freespeedTime.add(freespeedTime);
		if (route.getTravelTime().isDefined()) {
			stats.oldTime.add(route.getTravelTime().seconds());
			stats.newTimeWithOld.add(newTravelTime);
		}

		route.setTravelTime(newTravelTime);
		leg.setTravelTime((int) pathTravelTime);
	}

	/**
	 * Records when the event handlers (and thereby the observed travel times) were last reset. The handled event type is
	 * irrelevant; implementing a handler interface is only required so that the events manager calls {@link #reset(int)}.
	 */
	static final class ResetGuard implements PersonStuckEventHandler {

		private volatile int lastResetIteration = -1;

		@Override
		public void handleEvent(PersonStuckEvent event) {
			// nothing to do
		}

		@Override
		public void reset(int iteration) {
			this.lastResetIteration = iteration;
		}

		int getLastResetIteration() {
			return lastResetIteration;
		}
	}

	private static final class Listener implements ReplanningListener {

		private static final Logger log = LogManager.getLogger(TeleportedNetworkModeTravelTimeUpdater.class);

		private final Scenario scenario;
		private final Set<String> modes;
		/**
		 * Resolved anew in every iteration. The default bindings (TravelTimeCalculator) are singletons providing a live view,
		 * but other bindings might provide a new (snapshot) instance per lookup.
		 */
		private final Provider<Map<String, TravelTime>> travelTimesProvider;
		private final ResetGuard resetGuard;
		private final OutputDirectoryHierarchy outputDirectory;
		private boolean csvHeaderWritten = false;

		@Inject
		Listener(Scenario scenario, Provider<Map<String, TravelTime>> travelTimesProvider, ResetGuard resetGuard, OutputDirectoryHierarchy outputDirectory) {
			this.scenario = scenario;
			this.travelTimesProvider = travelTimesProvider;
			this.resetGuard = resetGuard;
			this.outputDirectory = outputDirectory;
			this.modes = getTeleportedNetworkModes(scenario.getConfig());

			// fail early at startup if a binding is missing
			resolveTravelTimes();
			log.info("Travel times of teleported network modes {} will be updated after each replanning.", new TreeSet<>(modes));
		}

		/**
		 * Returns the currently bound travel times of all teleported network modes.
		 */
		private Map<String, TravelTime> resolveTravelTimes() {
			Map<String, TravelTime> allTravelTimes = travelTimesProvider.get();
			Map<String, TravelTime> result = new TreeMap<>();
			for (String mode : modes) {
				TravelTime tt = allTravelTimes.get(mode);
				if (tt == null) {
					throw new IllegalStateException("No TravelTime bound for teleported network mode '" + mode + "'.");
				}
				result.put(mode, tt);
			}
			return result;
		}

		/**
		 * Low priority: run after all other (non-core) replanning listeners. The core replanning runs before anyway.
		 */
		@Override
		public double priority() {
			return -100;
		}

		@Override
		public void notifyReplanning(ReplanningEvent event) {
			if (modes.isEmpty()) {
				return;
			}

			if (resetGuard.getLastResetIteration() >= event.getIteration()) {
				throw new IllegalStateException("TravelTime data of iteration " + (event.getIteration() - 1) + " has already been reset" +
					" (event handlers reset for iteration " + resetGuard.getLastResetIteration() + "). Updating teleported network mode" +
					" travel times now would use free speed travel times only.");
			}

			Map<String, TravelTime> travelTimes = resolveTravelTimes();
			Map<String, ModeStats> stats = new TreeMap<>();
			travelTimes.keySet().forEach(mode -> stats.put(mode, new ModeStats()));

			Network network = scenario.getNetwork();
			Vehicles vehicles = scenario.getVehicles();
			// plan selection has already happened: only the selected plan is executed
			ParallelPersonAlgorithmUtils.run(scenario.getPopulation(), scenario.getConfig().global().getNumberOfThreads(), person -> {
				Plan plan = person.getSelectedPlan();
				if (plan != null) {
					updatePlan(plan, travelTimes, network, vehicles, stats);
				}
			});

			report(event.getIteration(), stats);
		}

		private void report(int iteration, Map<String, ModeStats> stats) {
			String file = outputDirectory.getOutputFilename(CSV_FILE);
			try (BufferedWriter writer = csvHeaderWritten ? IOUtils.getAppendingBufferedWriter(file) : IOUtils.getBufferedWriter(file)) {
				if (!csvHeaderWritten) {
					writer.write("iteration;mode;legs;skipped;ratio_new_old;ratio_new_freespeed");
					writer.newLine();
					csvHeaderWritten = true;
				}
				for (Map.Entry<String, ModeStats> e : stats.entrySet()) {
					ModeStats s = e.getValue();
					log.info("Updated travel times of {} {} legs in selected plans ({} skipped without departure time): new/old={}, new/freespeed={}",
						s.legs.sum(), e.getKey(), s.skipped.sum(), s.ratioNewToOld(), s.ratioNewToFreespeed());
					writer.write(iteration + ";" + e.getKey() + ";" + s.legs.sum() + ";" + s.skipped.sum() + ";"
						+ s.ratioNewToOld() + ";" + s.ratioNewToFreespeed());
					writer.newLine();
				}
			} catch (IOException ex) {
				throw new UncheckedIOException(ex);
			}
		}
	}
}
