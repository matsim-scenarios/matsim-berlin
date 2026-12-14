package org.matsim.run.scoring;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.matsim.application.analysis.population.VttsModule;
import org.matsim.application.analysis.population.VttsAttributes;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.contrib.vsp.scoring.RideScoringParamsFromCarParams;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.groups.RoutingConfigGroup;
import org.matsim.core.config.groups.ScoringConfigGroup;
import org.matsim.core.controler.Controler;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.population.PersonUtils;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.population.routes.RouteUtils;
import org.matsim.core.router.TripStructureUtils;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.core.scoring.ExperiencedPlansService;
import org.matsim.run.Activities;
import org.matsim.run.OpenBerlinScenario;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class DistanceDependentVttsScoringTest {

	private static final double RIDE_DRIVER_ALPHA = 1.5;

	private enum Scoring {
		BERLIN, BVWP_PERFORMING_ONLY, BVWP
	}

	@Test
	void convertsShortestBandToPerformingUtility() {
		var scoring = ConfigUtils.createConfig().scoring();
		scoring.setDefaultMarginalUtilityOfMoney(2.0);
		DistanceDependentVttsScoring.configurePerforming(scoring);
		assertEquals(8.54, scoring.getDefaultPerforming_utils_hr(), 1e-10);
	}

	@Test
	void interpolatesBetweenUpperClassBounds() {
		assertEquals(4.27, BvwpVtts.eurosPerHour(0), 1e-10);
		assertEquals(4.27, BvwpVtts.eurosPerHour(5000), 1e-10);
		assertEquals(4.27, BvwpVtts.eurosPerHour(10000), 1e-10);
		assertEquals(4.52, BvwpVtts.eurosPerHour(15000), 1e-10);
		assertEquals(4.77, BvwpVtts.eurosPerHour(20000), 1e-10);
		assertEquals(11.38, BvwpVtts.eurosPerHour(100000), 1e-10);
		assertEquals(16.97, BvwpVtts.eurosPerHour(500000), 1e-10);
		assertEquals(17.92, BvwpVtts.eurosPerHour(500001), 1e-10);
		assertEquals(17.92, BvwpVtts.eurosPerHour(600000), 1e-10);
	}

	@Test
	void correctsEveryLegUsingTheTripBeeline(@TempDir Path output) {
		for (String mobsim : List.of("qsim", "dsim")) {
			var berlin = run(output, mobsim, Scoring.BERLIN);
			// Hold performing utility constant to isolate the leg correction from the activity-score change.
			var performingOnly = run(output, mobsim, Scoring.BVWP_PERFORMING_ONLY);
			var bvwp = run(output, mobsim, Scoring.BVWP);

			for (var person : berlin.keySet()) {
				assertEquals(berlin.get(person).muse * 4.27 / 6, bvwp.get(person).muse, 1e-8);
			}
			checkDelta(mobsim, performingOnly, bvwp, "short", Map.of("car", 0.0));
			checkDelta(mobsim, performingOnly, bvwp, "boundary", Map.of("car", 0.0));
			checkDelta(mobsim, performingOnly, bvwp, "mixed", Map.of("walk", -0.005, "ride", -0.005));
		}
	}

	private record Result(double score, double muse, Map<String, Double> seconds) {}

	private static void checkDelta(String mobsim, Map<String, Result> off, Map<String, Result> on,
			String person, Map<String, Double> correctionPerHour) {
		var baseline = off.get(person);
		var corrected = on.get(person);
		assertEquals(correctionPerHour.keySet(), baseline.seconds.keySet());
		assertEquals(baseline.seconds, corrected.seconds);
		double expected = 0;
		for (var entry : baseline.seconds.entrySet()) {
			assertTrue(entry.getValue() > 0);
			expected += correctionPerHour.get(entry.getKey()) * entry.getValue() / 3600;
		}
		double actual = corrected.score - baseline.score;
		System.out.printf("%s %s  Performing only %.9f  BVWP %.9f  delta %+.9f%n",
			mobsim, person, baseline.score, corrected.score, actual);
		assertEquals(expected, actual, 1e-10, mobsim + " " + person);
	}

	private static Map<String, Result> run(Path output, String mobsim, Scoring scoring) {
		var config = ConfigUtils.createConfig();
		config.controller().setMobsim(mobsim);
		config.controller().setOutputDirectory(output.resolve(mobsim + "-" + scoring).toString());
		config.controller().setLastIteration(0);
		config.controller().setDumpDataAtEnd(false); // DSim does not write the partial scores file MATSim tries to copy.
		// Keep the prescribed car routes without adding access and egress walks.
		config.routing().setAccessEgressConsistencyCheck(RoutingConfigGroup.AccessEgressConsistencyCheck.disable);
		config.routing().clearTeleportedModeParams();
		config.routing().addTeleportedModeParams(new RoutingConfigGroup.TeleportedModeParams("walk").setTeleportedModeSpeed(1.0));
		config.routing().addTeleportedModeParams(new RoutingConfigGroup.TeleportedModeParams("ride").setTeleportedModeSpeed(10.0));

		// Import only Berlin's scoring. The network and plans are local to this test.
		var berlin = ConfigUtils.loadConfig("input/v7.2-pre-2.1/berlin-v7.2-pre-2.1-1pct.config.xml");
		ConfigUtils.copyFromTo(berlin.scoring(), config.scoring());
		Activities.addScoringParams(config, false, false);
		config.scoring().setTypicalDurationSource(ScoringConfigGroup.TypicalDurationSource.personAttribute);
		config.scenario().setSimulationPeriodInDays(OpenBerlinScenario.DEFAULT_SIMULATION_PERIOD_IN_DAYS);
		if (scoring != Scoring.BERLIN) DistanceDependentVttsScoring.configurePerforming(config.scoring());
		assertEquals(scoring == Scoring.BERLIN ? 6.0 : 4.27, config.scoring().getDefaultPerforming_utils_hr(), 1e-10);
		RideScoringParamsFromCarParams.setRideScoringParamsBasedOnCarParams(config.scoring(), RIDE_DRIVER_ALPHA);

		var scenario = ScenarioUtils.createScenario(config);
		var network = scenario.getNetwork();
		var a = NetworkUtils.createAndAddNode(network, Id.createNodeId("a"), new Coord(-100, 0));
		var b = NetworkUtils.createAndAddNode(network, Id.createNodeId("b"), new Coord(0, 0));
		var c = NetworkUtils.createAndAddNode(network, Id.createNodeId("c"), new Coord(10000, 0));
		var d = NetworkUtils.createAndAddNode(network, Id.createNodeId("d"), new Coord(10100, 0));
		NetworkUtils.createAndAddLink(network, Id.createLinkId("from"), a, b, 100, 10, 3600, 1);
		NetworkUtils.createAndAddLink(network, Id.createLinkId("middle"), b, c, 12000, 10, 3600, 1);
		NetworkUtils.createAndAddLink(network, Id.createLinkId("to"), c, d, 100, 10, 3600, 1);
		NetworkUtils.createAndAddLink(network, Id.createLinkId("back"), d, a, 10200, 10, 3600, 1);

		// Identical links and routes straddle the threshold only in activity coordinates.
		addTrip(scenario, "short", 9999, 1000, false);
		addTrip(scenario, "boundary", 10000, 3000, false);
		addTrip(scenario, "mixed", 10100, 2000, true);

		var controler = new Controler(scenario);
		controler.addOverridingModule(new VttsModule());
		if (scoring == Scoring.BVWP) {
			controler.addOverridingModule(DistanceDependentVttsScoring.module(RIDE_DRIVER_ALPHA));
		}
		controler.run();

		var experienced = controler.getInjector().getInstance(ExperiencedPlansService.class).getExperiencedPlans();
		var results = new HashMap<String, Result>();
		for (var person : scenario.getPopulation().getPersons().values()) {
			var plan = experienced.get(person.getId());
			var destination = TripStructureUtils.getTrips(plan).getFirst().getDestinationActivity();
			String id = person.getId().toString();
			double expectedCoefficient = id.equals("mixed") ? switch (scoring) {
				case BERLIN -> -9.0;
				case BVWP_PERFORMING_ONLY -> -6.405; // 1.5 additional driver hours at −4.27 utils/h.
				case BVWP -> -6.41; // Driver time plus the passenger's 4.27 - 4.275.
			} : 0.0;
			assertEquals(expectedCoefficient, VttsAttributes.getDouble(destination, VttsAttributes.TRAVEL_UTILITY), 1e-10);
			double money = Math.pow(2000.0 / PersonUtils.getIncome(person), 0.6);
			double muse = VttsAttributes.getMuse(destination);
			assertEquals((muse - expectedCoefficient) / money,
				VttsAttributes.getDouble(destination, VttsAttributes.VTTS), 1e-10);
			var seconds = new HashMap<String, Double>();
			for (Leg leg : TripStructureUtils.getLegs(plan)) {
				seconds.merge(leg.getMode(), leg.getTravelTime().seconds(), Double::sum);
			}
			results.put(id, new Result(person.getSelectedPlan().getScore(), muse, seconds));
		}
		return results;
	}

	private static void addTrip(Scenario scenario, String id, double metres, double income, boolean mixed) {
		var factory = scenario.getPopulation().getFactory();
		var person = factory.createPerson(Id.createPersonId(id));
		PopulationUtils.putSubpopulation(person, "person");
		PersonUtils.setIncome(person, income);
		PersonUtils.setTypicalDurations(person, List.of(new PersonUtils.TypicalDuration("home", 12 * 3600),
			new PersonUtils.TypicalDuration("work", 8 * 3600)));
		var plan = factory.createPlan();
		var home = factory.createActivityFromCoord("home", new Coord(0, 0));
		home.setLinkId(Id.createLinkId("from"));
		home.setEndTime(60);
		plan.addActivity(home);
		if (mixed) {
			// Both legs are shorter than 10 km, while the enclosing trip is longer.
			plan.addLeg(teleportedLeg("walk", "from", "middle", 300, 300));
			plan.addActivity(PopulationUtils.createStageActivityFromCoordLinkIdAndModePrefix(
				new Coord(300, 0), Id.createLinkId("middle"), "ride"));
			plan.addLeg(teleportedLeg("ride", "middle", "to", 9800, 980));
		} else {
			var car = factory.createLeg("car");
			car.setRoutingMode("car");
			car.setRoute(RouteUtils.createLinkNetworkRouteImpl(Id.createLinkId("from"),
				List.of(Id.createLinkId("middle")), Id.createLinkId("to")));
			plan.addLeg(car);
		}
		var work = factory.createActivityFromCoord("work", new Coord(metres, 0));
		work.setLinkId(Id.createLinkId("to"));
		plan.addActivity(work);
		person.addPlan(plan);
		scenario.getPopulation().addPerson(person);
	}

	private static Leg teleportedLeg(String mode, String from, String to, double distance, double seconds) {
		var leg = PopulationUtils.createLeg(mode);
		leg.setRoutingMode("ride");
		var route = RouteUtils.createGenericRouteImpl(Id.createLinkId(from), Id.createLinkId(to));
		route.setDistance(distance);
		route.setTravelTime(seconds);
		leg.setRoute(route);
		leg.setTravelTime(seconds);
		return leg;
	}
}
