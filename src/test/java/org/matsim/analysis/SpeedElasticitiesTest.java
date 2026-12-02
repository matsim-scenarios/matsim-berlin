package org.matsim.analysis;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.ConfigWriter;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.router.DefaultRoutingModules;
import org.matsim.core.router.DefaultRoutingRequest;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.facilities.ActivityFacility;
import org.matsim.prepare.PrepareSpeedExperiment;
import org.matsim.vehicles.MatsimVehicleReader;
import org.matsim.vehicles.MatsimVehicleWriter;
import org.matsim.vehicles.VehicleUtils;
import picocli.CommandLine;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class SpeedElasticitiesTest {

	@TempDir
	Path directory;

	@Test
	void reportsOwnAndCrossSpeedResponsesWithAbsoluteValues() throws Exception {
		Path base = write("base", 1, 1, 1, 100, 100, 100);
		Path bike = write("faster bike", 1.1, 1, 1, 110, 95, 100);
		Path slower = write("slower bike", 0.9, 1, 1, 95, 100, 100);
		Path car = write("faster car", 1, 1.1, 1, 100, 105, 100);
		Path slowerCar = write("slower car", 1, 0.9, 1, 100, 95, 100);
		Path walk = write("slower walk", 1, 1, 0.9, 100, 100, 90);
		// A prepared network has a different input path; the report must compare its saved link properties.
		var carConfig = ConfigUtils.loadConfig(car.resolve("normal.output_config.xml").toString());
		carConfig.network().setInputFile("prepared-network.xml.gz");
		new ConfigWriter(carConfig).write(car.resolve("normal.output_config.xml").toString());
		Path report = directory.resolve("comparison");
		assertEquals(0, new CommandLine(new ElasticitiesAnalysis()).execute("--speed", "--base", base.toString(),
			"--output", report.toString(), bike.toString(), slower.toString(), car.toString(), slowerCar.toString(), walk.toString()));
		Map<String, String> row = overview(report, "faster bike", "bike");
		assertEquals("1", row.get("Elasticity"));
		assertEquals("100", row.get("Base trips"));
		assertEquals("110", row.get("Trips"));
		assertEquals("10", row.get("Trip change [trips]"));
		assertEquals("10", row.get("Speed change [%]"));
		assertEquals("-0.5", overview(report, "faster bike", "car").get("Elasticity"));
		assertEquals("0.5", overview(report, "slower bike", "bike").get("Elasticity"));
		assertEquals("0.5", overview(report, "faster car", "car").get("Elasticity"));
		assertEquals("0.5", overview(report, "slower car", "car").get("Elasticity"));
		assertEquals("Car free-flow +10%", overview(report, "faster car", "car").get("Scenario"));
		assertEquals("54", table(report, "speeds.csv", "faster car", "car").get("Base speed [km/h]"));
		assertEquals("59.4", table(report, "speeds.csv", "faster car", "car").get("Speed [km/h]"));
		assertEquals("1.1", table(report, "speeds.csv", "faster car", "car").get("Factor"));
		assertEquals("Length-weighted car-link free-flow speed", table(report, "speeds.csv", "faster car", "car").get("Parameter"));
		assertEquals("1", overview(report, "slower walk", "walk").get("Elasticity"));
		assertEquals("1.1", table(report, "speeds.csv", "faster bike", "bike").get("Factor"));
		assertEquals("18", table(report, "speeds.csv", "faster bike", "bike").get("Base speed [km/h]"));
		assertEquals("19.8", table(report, "speeds.csv", "faster bike", "bike").get("Speed [km/h]"));
		assertEquals("19.8", table(report, "speeds.csv", "faster bike", "bike").get("Observed trip speed [km/h]"));
		String csv = Files.readString(report.resolve(ElasticitiesAnalysis.DIRECTORY).resolve("elasticities.csv"));
		assertFalse(csv.contains(",truck,"));
		assertTrue(csv.contains(",income,"));
		assertTrue(csv.contains(",age,"));
		String yaml = Files.readString(report.resolve("dashboard-1.yaml"));
		assertTrue(yaml.contains("Speed elasticities"));
		assertTrue(yaml.contains("analysis/elasticities/"));
		assertTrue(yaml.contains("Income") && yaml.contains("Age") && yaml.contains("speeds.csv"));
	}

	@Test
	void reportsUndefinedCasesAndRejectsMonetaryChanges() throws Exception {
		Path base = write("base", 1, 1, 1, 100, 100, 0);
		Path both = write("both", 1.1, 1.1, 1, 110, 110, 0);
		Path unchanged = write("unchanged", 1, 1, 1, 110, 100, 0);
		Path walk = write("new walking trips", 1, 1, 1.1, 100, 100, 1);
		Path report = directory.resolve("comparison");
		assertEquals(0, new CommandLine(new ElasticitiesAnalysis()).execute("--speed", "--base", base.toString(),
			"--output", report.toString(), both.toString(), unchanged.toString(), walk.toString()));
		assertEquals("Multiple speeds changed", overview(report, "both", "bike").get("Status"));
		assertEquals("", overview(report, "both", "bike").get("Elasticity"));
		assertEquals("No speed change", overview(report, "unchanged", "bike").get("Status"));
		assertEquals("No baseline trips", overview(report, "new walking trips", "walk").get("Status"));
		var config = ConfigUtils.loadConfig(both.resolve("normal.output_config.xml").toString());
		config.scoring().getOrCreateScoringParameters("person").getOrCreateModeParams("car").setMonetaryDistanceRate(-0.0003);
		new ConfigWriter(config).write(both.resolve("normal.output_config.xml").toString());
		assertNotEquals(0, new CommandLine(new ElasticitiesAnalysis()).execute("--speed", "--base", base.toString(),
			"--output", report.toString(), both.toString()));
	}

	@Test
	void preparesVehicleAndWalkingOverridesWithoutChangingTheSource() throws Exception {
		Path base = write("base", 1, 1, 1, 100, 100, 100);
		Path input = base.resolve("normal.output_config.xml");
		var config = ConfigUtils.loadConfig(input.toString());
		config.vehicles().setVehiclesFile("normal.output_vehicles.xml.gz");
		new ConfigWriter(config).write(input.toString());
		byte[] original = Files.readAllBytes(base.resolve("normal.output_vehicles.xml.gz"));
		byte[] originalNetwork = Files.readAllBytes(base.resolve("normal.output_network.xml.gz"));
		for (String mode : List.of("bike", "car", "walk", "base")) {
			Path prepared = directory.resolve("prepared-" + mode);
			assertEquals(0, new CommandLine(new PrepareSpeedExperiment()).execute("--config", input.toString(),
				"--output", prepared.toString(), "--mode", mode, "--factor", mode.equals("base") ? "1.0" : "1.1"));
			var adjusted = ConfigUtils.loadConfig(input.toString());
			ConfigUtils.applyCommandline(adjusted, Files.readAllLines(prepared.resolve("run.args")).toArray(String[]::new));
			var vehicles = VehicleUtils.createVehiclesContainer();
			new MatsimVehicleReader(vehicles).readFile(mode.equals("bike")
				? adjusted.vehicles().getVehiclesFile() : base.resolve("normal.output_vehicles.xml.gz").toString());
			assertEquals(mode.equals("bike") ? 5.5 : 5, vehicles.getVehicleTypes().get(Id.createVehicleTypeId("bike")).getMaximumVelocity(), 1e-12);
			assertEquals(Double.POSITIVE_INFINITY, vehicles.getVehicleTypes().get(Id.createVehicleTypeId("car")).getMaximumVelocity());
			assertEquals(20, vehicles.getVehicleTypes().get(Id.createVehicleTypeId("truck")).getMaximumVelocity(), 1e-12);
			var network = NetworkUtils.readNetwork(adjusted.network().getInputFileURL(adjusted.getContext()).toString());
			assertEquals(mode.equals("car") ? 33 : 30, network.getLinks().get(Id.createLinkId("car")).getFreespeed(), 1e-12);
			assertEquals(mode.equals("car") ? 11 : 10, network.getLinks().get(Id.createLinkId("shared")).getFreespeed(), 1e-12);
			assertEquals(5, network.getLinks().get(Id.createLinkId("bike-only")).getFreespeed(), 1e-12);
			assertEquals(12, network.getLinks().get(Id.createLinkId("pt-only")).getFreespeed(), 1e-12);
			assertEquals(mode.equals("walk") ? 1.32 : 1.2, adjusted.routing().getModeRoutingParams().get("walk").getTeleportedModeSpeed(), 1e-12);
		}
		assertArrayEquals(original, Files.readAllBytes(base.resolve("normal.output_vehicles.xml.gz")));
		assertArrayEquals(originalNetwork, Files.readAllBytes(base.resolve("normal.output_network.xml.gz")));
	}

	@Test
	void preparesCarReductionsAndRejectsUnrelatedNetworkChanges() throws Exception {
		Path base = write("base", 1, 1, 1, 100, 100, 100);
		Path prepared = directory.resolve("prepared-car");
		Path input = base.resolve("normal.output_config.xml");
		assertEquals(0, new CommandLine(new PrepareSpeedExperiment()).execute("--config", input.toString(),
			"--output", prepared.toString(), "--mode", "car", "--factor", "0.9"));
		var adjusted = ConfigUtils.loadConfig(input.toString());
		ConfigUtils.applyCommandline(adjusted, Files.readAllLines(prepared.resolve("run.args")).toArray(String[]::new));
		var reduced = NetworkUtils.readNetwork(adjusted.network().getInputFile());
		assertEquals(27, reduced.getLinks().get(Id.createLinkId("car")).getFreespeed(), 1e-12);
		assertEquals(9, reduced.getLinks().get(Id.createLinkId("shared")).getFreespeed(), 1e-12);
		assertEquals(5, reduced.getLinks().get(Id.createLinkId("bike-only")).getFreespeed(), 1e-12);

		for (String linkId : List.of("car", "bike-only")) {
			Path experiment = write("invalid-" + linkId, 1, 1.1, 1, 100, 105, 100);
			Path file = experiment.resolve("normal.output_network.xml.gz");
			var network = NetworkUtils.readNetwork(file.toString());
			network.getLinks().get(Id.createLinkId(linkId)).setFreespeed(40);
			NetworkUtils.writeNetwork(network, file.toString());
			var error = new StringWriter();
			var command = new CommandLine(new ElasticitiesAnalysis()).setErr(new PrintWriter(error));
			assertNotEquals(0, command.execute("--speed", "--base", base.toString(), "--output", directory.resolve("report").toString(), experiment.toString()));
			assertTrue(error.toString().contains(linkId.equals("car") ? "Non-uniform car-link speed factor" : "Speed changed on a link without car"));
		}
	}

	@Test
	void walkingOverrideChangesRoutedTravelTime() throws Exception {
		Path base = write("base", 1, 1, 1, 100, 100, 100);
		Path input = base.resolve("normal.output_config.xml"), prepared = directory.resolve("prepared");
		assertEquals(0, new CommandLine(new PrepareSpeedExperiment()).execute("--config", input.toString(),
			"--output", prepared.toString(), "--mode", "walk", "--factor", "2"));
		var config = ConfigUtils.loadConfig(input.toString());
		config.routing().getModeRoutingParams().get("walk").setBeelineDistanceFactor(1.0);
		assertEquals(500, walkingTime(config), 1e-12);
		ConfigUtils.applyCommandline(config, Files.readAllLines(prepared.resolve("run.args")).toArray(String[]::new));
		assertEquals(250, walkingTime(config), 1e-12);
	}

	private static double walkingTime(org.matsim.core.config.Config config) {
		var scenario = ScenarioUtils.createScenario(config);
		var factory = scenario.getActivityFacilities().getFactory();
		var from = factory.createActivityFacility(Id.create("from", ActivityFacility.class), new Coord(0, 0), Id.createLinkId("from"));
		var to = factory.createActivityFacility(Id.create("to", ActivityFacility.class), new Coord(600, 0), Id.createLinkId("to"));
		var person = scenario.getPopulation().getFactory().createPerson(Id.createPersonId("p"));
		var router = DefaultRoutingModules.createTeleportationRouter("walk", scenario, config.routing().getModeRoutingParams().get("walk"));
		return ((Leg) router.calcRoute(DefaultRoutingRequest.withoutAttributes(from, to, 0, person)).getFirst()).getTravelTime().seconds();
	}

	@Test
	void priceReportsStillWorkWithoutVehicleOutputs() throws Exception {
		Path base = write("base", 1, 1, 1, 100, 100, 100);
		Path experiment = write("price", 1, 1, 1, 100, 95, 100);
		Files.delete(base.resolve("normal.output_vehicles.xml.gz"));
		Files.delete(experiment.resolve("normal.output_vehicles.xml.gz"));
		var config = ConfigUtils.loadConfig(experiment.resolve("normal.output_config.xml").toString());
		config.scoring().getOrCreateScoringParameters("person").getOrCreateModeParams("car").setMonetaryDistanceRate(-0.00022);
		new ConfigWriter(config).write(experiment.resolve("normal.output_config.xml").toString());
		Path report = directory.resolve("comparison");
		assertEquals(0, new CommandLine(new ElasticitiesAnalysis()).execute("--base", base.toString(),
			"--output", report.toString(), experiment.toString()));
		assertTrue(Files.readString(report.resolve("dashboard-1.yaml")).contains("Price elasticities"));
		assertEquals("-0.5", read(report.resolve(ElasticitiesAnalysis.DIRECTORY).resolve("elasticities.csv"), "price", "car", true).get("Elasticity"));
	}

	private Path write(String name, double bike, double car, double walk, int bikeTrips, int carTrips, int walkTrips) throws Exception {
		Path run = Files.createDirectories(directory.resolve(name));
		var config = ConfigUtils.createConfig();
		config.plans().setInputFile("calibrated.output_plans.xml.gz");
		config.network().setInputFile("normal.output_network.xml.gz");
		config.routing().setNetworkModes(List.of("car", "bike"));
		config.routing().getOrCreateModeRoutingParams("walk").setTeleportedModeSpeed(1.2 * walk);
		var person = config.scoring().getOrCreateScoringParameters("person");
		person.getOrCreateModeParams("car").setMonetaryDistanceRate(-0.0002);
		person.getOrCreateModeParams("pt").setDailyMonetaryConstant(-2);
		new ConfigWriter(config).write(run.resolve("normal.output_config.xml").toString());
		var vehicles = VehicleUtils.createVehiclesContainer();
		// Berlin's car vehicle has no finite cap. Car factors are represented by the network below.
		for (var mode : Map.of("bike", 5 * bike, "car", Double.POSITIVE_INFINITY, "truck", 20.0).entrySet()) {
			var type = VehicleUtils.createVehicleType(Id.createVehicleTypeId(mode.getKey()));
			type.setMaximumVelocity(mode.getValue());
			vehicles.addVehicleType(type);
		}
		new MatsimVehicleWriter(vehicles).writeFile(run.resolve("normal.output_vehicles.xml.gz").toString());
		var network = NetworkUtils.createNetwork();
		var factory = network.getFactory();
		var from = factory.createNode(Id.createNodeId("from"), new Coord(0, 0));
		var to = factory.createNode(Id.createNodeId("to"), new Coord(600, 0));
		network.addNode(from);
		network.addNode(to);
		for (String id : List.of("car", "shared", "bike-only", "pt-only")) {
			var link = factory.createLink(Id.createLinkId(id), from, to);
			link.setAllowedModes(switch (id) {
				case "car" -> Set.of("car");
				case "shared" -> Set.of("car", "bike", "pt");
				case "bike-only" -> Set.of("bike");
				default -> Set.of("pt");
			});
			link.setLength(id.equals("shared") ? 300 : 100);
			link.setFreespeed(switch (id) { case "car" -> 30 * car; case "shared" -> 10 * car; case "bike-only" -> 5; default -> 12; });
			link.setCapacity(1200);
			link.setNumberOfLanes(1);
			network.addLink(link);
		}
		NetworkUtils.writeNetwork(network, run.resolve("normal.output_network.xml.gz").toString());
		compressed(run.resolve("normal.output_persons.csv.gz"), "person;subpopulation;age;income;employment;economic_status;zone\n"
			+ "p;person;25;1000;job_full_time;low;1\ngoods;goodsTraffic;;;;;\n");
		compressed(run.resolve("normal.output_trips.csv.gz"), "person;main_mode;traveled_distance;trav_time\n"
			+ ("p;bike;600;" + 120 / bike + "\n").repeat(bikeTrips)
			+ ("p;car;600;" + 20 / car + "\n").repeat(carTrips)
			+ ("p;walk;600;" + 500 / walk + "\n").repeat(walkTrips)
			+ "p;pt;600;120\n".repeat(40) + "goods;truck;600;60\np;truck;600;60\n");
		return run;
	}

	private static void compressed(Path path, String content) throws IOException {
		try (var output = new GZIPOutputStream(Files.newOutputStream(path))) { output.write(content.getBytes(StandardCharsets.UTF_8)); }
	}

	private static Map<String, String> overview(Path report, String experiment, String mode) throws IOException {
		return read(report.resolve(ElasticitiesAnalysis.DIRECTORY).resolve("elasticities.csv"), experiment, mode, true);
	}

	private static Map<String, String> table(Path report, String file, String experiment, String mode) throws IOException {
		return read(report.resolve(ElasticitiesAnalysis.DIRECTORY).resolve(file), experiment, mode, false);
	}

	private static Map<String, String> read(Path file, String experiment, String mode, boolean overview) throws IOException {
		try (var csv = CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).build().parse(Files.newBufferedReader(file))) {
			return csv.stream().filter(row -> row.get("Experiment").equals(experiment) && row.get("Mode").equals(mode)
				&& (!overview || row.get("Category").equals(ElasticitiesAnalysis.ALL))).map(CSVRecord::toMap).findFirst().orElseThrow();
		}
	}
}
