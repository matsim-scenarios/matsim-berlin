package org.matsim.run;

import com.google.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.api.core.v01.population.Activity;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.api.core.v01.population.Population;
import org.matsim.core.api.experimental.events.EventsManager;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.groups.ControllerConfigGroup;
import org.matsim.core.config.groups.ReplanningConfigGroup;
import org.matsim.core.config.groups.RoutingConfigGroup;
import org.matsim.core.config.groups.ScoringConfigGroup;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.controler.Controler;
import org.matsim.core.controler.OutputDirectoryHierarchy;
import org.matsim.core.controler.events.ReplanningEvent;
import org.matsim.core.controler.listener.ReplanningListener;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.core.population.routes.RouteUtils;
import org.matsim.core.replanning.strategies.DefaultPlanStrategiesModule;
import org.matsim.core.router.TripStructureUtils;
import org.matsim.core.router.util.TravelTime;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.dsim.DSimConfigGroup;
import org.matsim.testcases.MatsimTestUtils;
import org.matsim.vehicles.Vehicle;
import org.matsim.vehicles.VehicleType;
import org.matsim.vehicles.VehicleUtils;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TeleportedNetworkModeTravelTimeUpdaterTest {

	@RegisterExtension
	private final MatsimTestUtils utils = new MatsimTestUtils();

	/**
	 * Link travel time of 50 s before 1000 s, 200 s afterwards.
	 */
	private static final TravelTime TIME_DEPENDENT = (link, time, person, vehicle) -> time < 1000 ? 50 : 200;

	/**
	 * Free speed travel time, capped by the vehicle's maximum velocity.
	 */
	private static final TravelTime FREESPEED = (link, time, person, vehicle) ->
		link.getLength() / Math.min(vehicle.getType().getMaximumVelocity(), link.getFreespeed());

	// ---------------------------------------------------------------------------------------------------------------
	// unit tests of the travel time computation
	// ---------------------------------------------------------------------------------------------------------------

	private Scenario scenario;
	private Person person;

	@BeforeEach
	void setUp() {
		scenario = ScenarioUtils.createScenario(ConfigUtils.createConfig());
		Network network = scenario.getNetwork();

		// chain of three links with 100 m length and 10 m/s free speed
		Node n0 = NetworkUtils.createAndAddNode(network, Id.createNodeId("0"), new Coord(0, 0));
		Node n1 = NetworkUtils.createAndAddNode(network, Id.createNodeId("1"), new Coord(100, 0));
		Node n2 = NetworkUtils.createAndAddNode(network, Id.createNodeId("2"), new Coord(200, 0));
		Node n3 = NetworkUtils.createAndAddNode(network, Id.createNodeId("3"), new Coord(300, 0));
		NetworkUtils.createAndAddLink(network, Id.createLinkId("01"), n0, n1, 100, 10, 1000, 1);
		NetworkUtils.createAndAddLink(network, Id.createLinkId("12"), n1, n2, 100, 10, 1000, 1);
		NetworkUtils.createAndAddLink(network, Id.createLinkId("23"), n2, n3, 100, 10, 1000, 1);

		person = scenario.getPopulation().getFactory().createPerson(Id.createPersonId("p"));

		// ride vehicle with 5 m/s max velocity, i.e. slower than the free speed of the links
		VehicleType rideType = VehicleUtils.createVehicleType(Id.create(TransportMode.ride, VehicleType.class));
		rideType.setMaximumVelocity(5);
		scenario.getVehicles().addVehicleType(rideType);
		Id<Vehicle> rideVehicle = Id.createVehicleId("p_ride");
		scenario.getVehicles().addVehicle(VehicleUtils.createVehicle(rideVehicle, rideType));
		VehicleUtils.insertVehicleIdsIntoAttributes(person, Map.of(TransportMode.ride, rideVehicle));
	}

	/**
	 * Adds an activity on the start link (a plan must start with an activity and alternate), the leg and an activity on
	 * the end link.
	 */
	private Leg createLeg(Plan plan, String mode, double departureTime, String startLink, String endLink) {
		if (plan.getPlanElements().isEmpty()) {
			PopulationUtils.createAndAddActivityFromLinkId(plan, "h", Id.createLinkId(startLink));
		}
		Leg leg = PopulationUtils.createAndAddLeg(plan, mode);
		PopulationUtils.createAndAddActivityFromLinkId(plan, "w", Id.createLinkId(endLink));
		NetworkRoute route = RouteUtils.createLinkNetworkRouteImpl(Id.createLinkId(startLink),
			startLink.equals(endLink) ? List.of() : List.of(Id.createLinkId("12")), Id.createLinkId(endLink));
		route.setTravelTime(999);
		leg.setRoute(route);
		leg.setTravelTime(999);
		leg.setDepartureTime(departureTime);
		return leg;
	}

	private TeleportedNetworkModeTravelTimeUpdater.ModeStats update(Plan plan, TravelTime travelTime) {
		Map<String, TeleportedNetworkModeTravelTimeUpdater.ModeStats> stats = Map.of(TransportMode.ride, new TeleportedNetworkModeTravelTimeUpdater.ModeStats());
		TeleportedNetworkModeTravelTimeUpdater.updatePlan(plan, Map.of(TransportMode.ride, travelTime),
			scenario.getNetwork(), scenario.getVehicles(), stats);
		return stats.get(TransportMode.ride);
	}

	@Test
	void travelTimeFollowsRouteAndDepartureTime() {
		Plan plan = PopulationUtils.createPlan(person);
		Leg early = createLeg(plan, TransportMode.ride, 0, "01", "23");
		Leg late = createLeg(plan, TransportMode.ride, 1000, "01", "23");
		List<Id<Link>> linksBefore = ((NetworkRoute) early.getRoute()).getLinkIds();

		TeleportedNetworkModeTravelTimeUpdater.ModeStats stats = update(plan, TIME_DEPENDENT);

		// path: link 12 only (departure link not counted); arrival link: 100 m / min(5, 10) m/s = 20 s
		assertThat(early.getTravelTime().seconds()).isEqualTo(50);
		assertThat(early.getRoute().getTravelTime().seconds()).isEqualTo(70);
		assertThat(late.getTravelTime().seconds()).isEqualTo(200);
		assertThat(late.getRoute().getTravelTime().seconds()).isEqualTo(220);

		// no re-route
		assertThat(((NetworkRoute) early.getRoute()).getLinkIds()).isEqualTo(linksBefore);

		// free speed per leg: 20 s (link 12) + 20 s (arrival link) = 40 s
		assertThat(stats.legs.sum()).isEqualTo(2);
		assertThat(stats.skipped.sum()).isZero();
		assertThat(stats.ratioNewToFreespeed()).isEqualTo((70 + 220) / 80.0);
		assertThat(stats.ratioNewToOld()).isEqualTo((70 + 220) / (2 * 999.0));
	}

	@Test
	void freespeedTravelTimeGivesRatioOne() {
		Plan plan = PopulationUtils.createPlan(person);
		Leg leg = createLeg(plan, TransportMode.ride, 0, "01", "23");

		TeleportedNetworkModeTravelTimeUpdater.ModeStats stats = update(plan, FREESPEED);

		assertThat(leg.getRoute().getTravelTime().seconds()).isEqualTo(40);
		assertThat(stats.ratioNewToFreespeed()).isEqualTo(1.0);
	}

	@Test
	void otherModesAreUntouched() {
		Plan plan = PopulationUtils.createPlan(person);
		Leg car = createLeg(plan, TransportMode.car, 0, "01", "23");

		TeleportedNetworkModeTravelTimeUpdater.ModeStats stats = update(plan, TIME_DEPENDENT);

		assertThat(car.getTravelTime().seconds()).isEqualTo(999);
		assertThat(car.getRoute().getTravelTime().seconds()).isEqualTo(999);
		assertThat(stats.legs.sum()).isZero();
	}

	@Test
	void sameStartAndEndLinkTakesNoTime() {
		Plan plan = PopulationUtils.createPlan(person);
		Leg leg = createLeg(plan, TransportMode.ride, 0, "12", "12");

		update(plan, TIME_DEPENDENT);

		assertThat(leg.getTravelTime().seconds()).isZero();
		assertThat(leg.getRoute().getTravelTime().seconds()).isZero();
	}

	@Test
	void legWithoutDepartureTimeIsSkipped() {
		Plan plan = PopulationUtils.createPlan(person);
		Leg leg = createLeg(plan, TransportMode.ride, 0, "01", "23");
		leg.setDepartureTimeUndefined();

		TeleportedNetworkModeTravelTimeUpdater.ModeStats stats = update(plan, TIME_DEPENDENT);

		assertThat(stats.skipped.sum()).isEqualTo(1);
		assertThat(stats.legs.sum()).isZero();
		assertThat(leg.getRoute().getTravelTime().seconds()).isEqualTo(999);
	}

	@Test
	void teleportedModesDependOnMobsim() {
		Config config = ConfigUtils.createConfig();
		config.routing().setNetworkModes(Set.of("car", "truck", "freight", "ride", "bike"));
		config.qsim().setMainModes(Set.of("car", "truck", "freight", "bike"));
		ConfigUtils.addOrGetModule(config, DSimConfigGroup.class).setNetworkModes(Set.of("car", "truck", "freight"));

		config.controller().setMobsim(ControllerConfigGroup.MobsimType.qsim.name());
		assertThat(TeleportedNetworkModeTravelTimeUpdater.getTeleportedNetworkModes(config)).containsExactlyInAnyOrder("ride");

		config.controller().setMobsim(ControllerConfigGroup.MobsimType.dsim.name());
		assertThat(TeleportedNetworkModeTravelTimeUpdater.getTeleportedNetworkModes(config)).containsExactlyInAnyOrder("ride", "bike");
	}

	// ---------------------------------------------------------------------------------------------------------------
	// integration tests with a full (qsim) controler run
	// ---------------------------------------------------------------------------------------------------------------

	/** String, not Id: the Id caches are reset between tests (AutoResetIdCaches from the matsim test-jar). */
	private static final String RIDE_PERSON = "rider";
	private static final double MARKER_SELECTED = 1;
	private static final double MARKER_UNSELECTED = 2;
	/** free speed travel time of the ride route: bottleneck 1000 m / 10 m/s + arrival link 100 m / 10 m/s */
	private static final double RIDE_FREESPEED_TIME = 110;

	/**
	 * Start link -> bottleneck (1000 m, 10 m/s, 300 veh/h) -> end link. 50 cars depart at 08:00 and congest the bottleneck.
	 * The ride person has two plans with the same route and departure time: plan A (selected, score 0, route travel time
	 * {@link #MARKER_SELECTED}) and plan B (not selected, high score, route travel time {@link #MARKER_UNSELECTED}).
	 * With the BestScore selector, plan B is selected in the replanning of iteration 1.
	 */
	private Controler createControler(int lastIteration, String outputDirectory) {
		Config config = ConfigUtils.createConfig();
		config.controller().setOutputDirectory(outputDirectory);
		config.controller().setOverwriteFileSetting(OutputDirectoryHierarchy.OverwriteFileSetting.deleteDirectoryIfExists);
		config.controller().setLastIteration(lastIteration);
		config.controller().setWriteEventsInterval(0);
		config.controller().setMobsim(ControllerConfigGroup.MobsimType.qsim.name());

		config.routing().setNetworkModes(Set.of(TransportMode.car, TransportMode.ride));
		config.routing().removeTeleportedModeParams(TransportMode.ride);
		// the ride test plans have no access/egress legs; otherwise PersonPrepareForSim would re-route them in every
		// prepareForMobsim (after the handler reset, i.e. with free speed) and overwrite the travel times under test
		config.routing().setAccessEgressConsistencyCheck(RoutingConfigGroup.AccessEgressConsistencyCheck.disable);
		config.qsim().setMainModes(Set.of(TransportMode.car));
		config.qsim().setEndTime(24 * 3600);

		config.scoring().addActivityParams(new ScoringConfigGroup.ActivityParams("h").setTypicalDuration(12 * 3600));
		config.scoring().addActivityParams(new ScoringConfigGroup.ActivityParams("w").setTypicalDuration(8 * 3600));

		config.replanning().addStrategySettings(new ReplanningConfigGroup.StrategySettings()
			.setStrategyName(DefaultPlanStrategiesModule.DefaultSelector.BestScore)
			.setWeight(1.0));

		Scenario sc = ScenarioUtils.createScenario(config);
		Network network = sc.getNetwork();
		Node n0 = NetworkUtils.createAndAddNode(network, Id.createNodeId("0"), new Coord(0, 0));
		Node n1 = NetworkUtils.createAndAddNode(network, Id.createNodeId("1"), new Coord(100, 0));
		Node n2 = NetworkUtils.createAndAddNode(network, Id.createNodeId("2"), new Coord(1100, 0));
		Node n3 = NetworkUtils.createAndAddNode(network, Id.createNodeId("3"), new Coord(1200, 0));
		Set<String> modes = Set.of(TransportMode.car, TransportMode.ride);
		NetworkUtils.createAndAddLink(network, Id.createLinkId("start"), n0, n1, 100, 10, 10000, 1).setAllowedModes(modes);
		NetworkUtils.createAndAddLink(network, Id.createLinkId("bottleneck"), n1, n2, 1000, 10, 300, 1).setAllowedModes(modes);
		NetworkUtils.createAndAddLink(network, Id.createLinkId("end"), n2, n3, 100, 10, 10000, 1).setAllowedModes(modes);
		// return link: the router requires a strongly connected network; not used by the agents
		NetworkUtils.createAndAddLink(network, Id.createLinkId("back"), n3, n0, 1200, 10, 10000, 1).setAllowedModes(modes);

		Population population = sc.getPopulation();
		for (int i = 0; i < 50; i++) {
			Person car = population.getFactory().createPerson(Id.createPersonId("car_" + i));
			Plan plan = population.getFactory().createPlan();
			plan.addActivity(home());
			Leg leg = population.getFactory().createLeg(TransportMode.car);
			TripStructureUtils.setRoutingMode(leg, TransportMode.car);
			plan.addLeg(leg);
			plan.addActivity(work());
			car.addPlan(plan);
			population.addPerson(car);
		}

		Person rider = population.getFactory().createPerson(Id.createPersonId(RIDE_PERSON));
		Plan planA = createRidePlan(sc, MARKER_SELECTED);
		planA.setScore(0.0);
		Plan planB = createRidePlan(sc, MARKER_UNSELECTED);
		planB.setScore(1e6);
		rider.addPlan(planA);
		rider.addPlan(planB);
		rider.setSelectedPlan(planA);
		population.addPerson(rider);

		Controler controler = new Controler(sc);
		// ride uses the congested car travel times, as in the Berlin scenario
		controler.addOverridingModule(new OpenBerlinScenario.TravelTimeBinding(true));
		controler.addOverridingModule(new TeleportedNetworkModeTravelTimeUpdater());
		return controler;
	}

	private static Activity home() {
		Activity act = PopulationUtils.createActivityFromLinkId("h", Id.createLinkId("start"));
		act.setEndTime(8 * 3600);
		return act;
	}

	private static Activity work() {
		return PopulationUtils.createActivityFromLinkId("w", Id.createLinkId("end"));
	}

	private static Plan createRidePlan(Scenario sc, double markerTravelTime) {
		Plan plan = sc.getPopulation().getFactory().createPlan();
		plan.addActivity(home());
		Leg leg = sc.getPopulation().getFactory().createLeg(TransportMode.ride);
		TripStructureUtils.setRoutingMode(leg, TransportMode.ride);
		NetworkRoute route = RouteUtils.createLinkNetworkRouteImpl(Id.createLinkId("start"),
			List.of(Id.createLinkId("bottleneck")), Id.createLinkId("end"));
		route.setTravelTime(markerTravelTime);
		leg.setRoute(route);
		leg.setTravelTime(markerTravelTime);
		leg.setDepartureTime(8 * 3600);
		plan.addLeg(leg);
		plan.addActivity(work());
		return plan;
	}

	private static double rideRouteTravelTime(Plan plan) {
		return TripStructureUtils.getLegs(plan).getFirst().getRoute().getTravelTime().seconds();
	}

	@Test
	void updatesSelectedPlanAfterReplanning() {
		Controler controler = createControler(1, utils.getOutputDirectory());
		controler.run();

		Person rider = controler.getScenario().getPopulation().getPersons().get(Id.createPersonId(RIDE_PERSON));
		Plan selected = rider.getSelectedPlan();
		Plan other = rider.getPlans().stream().filter(p -> p != selected).findFirst().orElseThrow();

		// plan B (high score) is selected by the (core) replanning of iteration 1. The updater must run after that,
		// otherwise plan B would still carry its marker.
		assertThat(rideRouteTravelTime(selected)).isNotEqualTo(MARKER_UNSELECTED);

		// congested times of iteration 0 must be used, not free speed times of already reset travel time data
		assertThat(rideRouteTravelTime(selected)).isGreaterThan(1.5 * RIDE_FREESPEED_TIME);

		// only the selected plan is updated: plan A, selected before the replanning, keeps its marker
		assertThat(rideRouteTravelTime(other)).isEqualTo(MARKER_SELECTED);
	}

	@Test
	void firstIterationIsNotUpdated() {
		Controler controler = createControler(0, utils.getOutputDirectory());
		controler.run();

		Person rider = controler.getScenario().getPopulation().getPersons().get(Id.createPersonId(RIDE_PERSON));
		assertThat(rideRouteTravelTime(rider.getSelectedPlan())).isEqualTo(MARKER_SELECTED);
	}

	@Test
	void failsIfTravelTimesWereAlreadyReset() {
		Controler controler = createControler(1, utils.getOutputDirectory());
		controler.addOverridingModule(new AbstractModule() {
			@Override
			public void install() {
				addControllerListenerBinding().to(EarlyReset.class);
			}
		});

		assertThatThrownBy(controler::run).hasStackTraceContaining("has already been reset");
	}

	/**
	 * Resets all event handlers before the updater runs (higher priority within the non-core replanning listeners), as a
	 * misplaced reset would. Not private: Guice needs a non-private no-arg constructor.
	 */
	static final class EarlyReset implements ReplanningListener {

		@Inject
		private EventsManager eventsManager;

		@Override
		public double priority() {
			return 100;
		}

		@Override
		public void notifyReplanning(ReplanningEvent event) {
			eventsManager.resetHandlers(event.getIteration());
		}
	}
}
