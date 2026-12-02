/*
package org.matsim.analysis;

import org.apache.commons.csv.CSVFormat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.ConfigWriter;
import org.matsim.core.config.groups.ScoringConfigGroup.ModeParams;
import picocli.CommandLine;
import org.matsim.testcases.MatsimTestUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.GZIPOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

class ElasticitiesAnalysisTest {

	@RegisterExtension
	public MatsimTestUtils utils = new MatsimTestUtils();

	@TempDir
	Path directory;

	@Test
	void countsOnlyPersonTripsAndUsesTripsDashboardDemographicBins() throws IOException {
		write("base", config(1, 1), 70, 30, 50);
		write("experiment-a", config(1.1, 1), 80, 15, 55);
		write("experiment-b", config(1, 1.6), 75, 35, 35);
		var result = ElasticitiesAnalysis.run(directory);

		assertThat(result.groups()).containsExactly(ElasticitiesAnalysis.ALL, "age", "income", "employment", "economic_status", "zone");
		var car = overview(result, "experiment-a", "car");
		assertThat(car.baseTrips()).isEqualTo(100);
		assertThat(car.trips()).isEqualTo(95);
		assertThat(car.tripDelta()).isEqualTo(-5);
		assertThat(car.carFactor()).isCloseTo(1.1, within(1e-12));
		assertThat(car.elasticity()).isCloseTo(-0.5, within(1e-12));
		assertThat(car.tripChange()).isCloseTo(-5, within(1e-12));
		assertThat(car.scenario()).isEqualTo("Car +10%");
		assertThat(overview(result, "experiment-a", "pt").elasticity()).isCloseTo(1, within(1e-12));
		assertThat(overview(result, "experiment-b", "pt").elasticity()).isCloseTo(-0.5, within(1e-12));
		assertThat(overview(result, "base", "car").elasticity()).isNull();
		assertThat(result.rows()).noneMatch(r -> r.mode().startsWith("truck") || r.mode().equals("freight"));
		assertThat(result.rows().stream().map(ElasticitiesAnalysis.Row::mode).distinct())
			.containsExactlyInAnyOrder("bike", "car", "pt", "ride", "walk");

		var income = row(result, "experiment-a", "income", "1000 - 1250", "car");
		assertThat(income.baseTrips()).isEqualTo(70);
		assertThat(income.trips()).isEqualTo(80);
		assertThat(income.elasticity()).isCloseTo(10.0 / 7, within(1e-12));
		assertThat(row(result, "experiment-a", "age", "25 - 35", "car").baseTrips()).isEqualTo(70);
		assertThat(row(result, "experiment-a", "age", "66+", "car").elasticity()).isCloseTo(-5, within(1e-12));
		assertThat(row(result, "experiment-a", "employment", "retiree", "car").baseTrips()).isEqualTo(30);
		assertThat(row(result, "experiment-a", "economic_status", "low", "car").baseTrips()).isEqualTo(70);
		assertThat(row(result, "experiment-a", "zone", "1", "car").baseTrips()).isEqualTo(70);
		assertThat(row(result, "experiment-a", "income", "Unknown", "walk").trips()).isEqualTo(1);
		assertThat(row(result, "experiment-a", "age", "Unknown", "walk").trips()).isEqualTo(1);
		assertThat(row(result, "experiment-a", "income", "3000 - 3500", "pt").status()).isEqualTo("No baseline trips");
		assertThat(result.rows().stream().filter(r -> r.experiment().equals("experiment-a") && r.category().equals("income") && r.mode().equals("car"))
			.mapToLong(ElasticitiesAnalysis.Row::baseTrips).sum()).isEqualTo(car.baseTrips());

		String table = Files.readString(directory.resolve(ElasticitiesAnalysis.DIRECTORY).resolve("group-2.csv"));
		assertThat(table).contains("Trip change [trips]", "Car +10%", "1000 - 1250").doesNotContain("goodsTraffic", "truck");
		try (var csv = CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).build()
			.parse(Files.newBufferedReader(directory.resolve(ElasticitiesAnalysis.DIRECTORY).resolve("prices.csv")))) {
			var price = csv.stream().filter(r -> r.get("Experiment").equals("experiment-a")).findFirst().orElseThrow();
			assertThat(price.get("Base car rate [EUR/km]")).isEqualTo("-0.2");
			assertThat(price.get("Car rate [EUR/km]")).isEqualTo("-0.22");
			assertThat(price.get("PT daily constant [EUR/day]")).isEqualTo("-0.805866");
		}
	}

	@Test
	void runClassGeneratesExactlyOneDashboardWithoutSimulating() throws IOException {
		// Keep the preview in the normal MATSim test output directory for inspection in SimWrapper.
		directory = Path.of(utils.getOutputDirectory());
		write("base", config(1, 1), 70, 30, 50);
		write("car-0.9_pt-1.0", config(0.9, 1), 75, 30, 45);
		write("car-1.1_pt-1.0", config(1.1, 1), 65, 30, 55);
		write("car-1.0_pt-0.9", config(1, 0.9), 70, 25, 55);
		write("car-1.0_pt-1.1", config(1, 1.1), 70, 35, 45);
		int code = new CommandLine(new ElasticitiesAnalysis()).execute("--output", directory.toString());
		assertThat(code).isZero();
		try (var files = Files.list(directory)) {
			assertThat(files.filter(p -> p.getFileName().toString().matches("dashboard-.*\\.yaml")).count()).isEqualTo(1);
		}
		String dashboard = Files.readString(directory.resolve("dashboard-1.yaml"));
		assertThat(dashboard).contains("Price elasticities", "Overview", "Age", "Income", "Employment", "Economic status", "Zone",
			"Trip change [trips]", "prices.csv").doesNotContain("interactive: dropdown", "Trips (calibration)", "goodsTraffic", "All subpopulations");
		for (String category : ElasticitiesAnalysis.CATEGORIES) {
			for (String mode : new String[]{"Bike", "Car", "PT", "Ride", "Walk"})
				assertThat(dashboard).contains(mode + " trip elasticity by " + category.replace('_', ' '));
		}
		assertThat(directory.resolve("simwrapper-config.yaml")).exists();
		System.out.println("SimWrapper dashboard preview: " + directory.toAbsolutePath());
	}

	@Test
	void reportsDemandChangesWithoutAttributingCombinedPriceChanges() throws IOException {
		write("base", config(1, 1), 70, 30, 50);
		write("both", config(1.1, 2), 80, 15, 55);
		var row = overview(ElasticitiesAnalysis.run(directory), "both", "car");
		assertThat(row.tripDelta()).isEqualTo(-5);
		assertThat(row.tripChange()).isCloseTo(-5, within(1e-12));
		assertThat(row.elasticity()).isNull();
		assertThat(row.status()).isEqualTo("Multiple prices changed");
	}

	@Test
	void unchangedPricesDoNotProduceAnElasticity() throws IOException {
		write("base", config(1, 1), 70, 30, 50);
		write("unchanged", config(1, 1), 80, 15, 55);
		var row = overview(ElasticitiesAnalysis.run(directory), "unchanged", "car");
		assertThat(row.elasticity()).isNull();
		assertThat(row.status()).isEqualTo("No price change");
	}

	@Test
	void zeroExperimentDemandHasAFiniteElasticity() throws IOException {
		write("base", config(1, 1), 70, 30, 50);
		write("zero", config(2, 1), 0, 0, 50);
		assertThat(overview(ElasticitiesAnalysis.run(directory), "zero", "car").elasticity()).isEqualTo(-1);
	}

	@Test
	void readsCompressedOutputAndHandlesMissingDemographicColumns() throws IOException {
		write("base", config(1, 1), 70, 30, 50);
		write("experiment", config(1.1, 1), 80, 15, 55);
		Path run = directory.resolve("experiment");
		Files.writeString(run.resolve("example.output_persons.csv"), "person;subpopulation\np1;person\np2;person\np3;person\ngoods;goodsTraffic\n");
		Path trips = run.resolve("example.output_trips.csv");
		try (var gzip = new GZIPOutputStream(Files.newOutputStream(Path.of(trips + ".gz")))) {
			gzip.write(Files.readString(trips).getBytes(StandardCharsets.UTF_8));
		}
		Files.delete(trips);
		var result = ElasticitiesAnalysis.run(directory);
		assertThat(overview(result, "experiment", "car").trips()).isEqualTo(95);
		assertThat(row(result, "experiment", "income", "Unknown", "car").trips()).isEqualTo(95);
	}

	@Test
	void rejectsDifferentSamplesAndIncompleteResults() throws IOException {
		write("base", config(1, 1), 70, 30, 50);
		var other = config(1.1, 1);
		other.qsim().setFlowCapFactor(0.1);
		write("other", other, 80, 15, 55);
		assertThatThrownBy(() -> ElasticitiesAnalysis.run(directory)).hasMessageContaining("sample/capacity");
		Files.delete(directory.resolve("other/example.output_trips.csv"));
		assertThatThrownBy(() -> ElasticitiesAnalysis.run(directory)).hasMessageContaining("trips.csv");
		write("other", config(1.1, 1), 80, 15, 55);
		Files.delete(directory.resolve("other/example.output_config.xml"));
		assertThatThrownBy(() -> ElasticitiesAnalysis.run(directory)).hasMessageContaining("config.xml");
	}

	@Test
	void rejectsNonUniformPriceFactorsAcrossScoringGroups() throws IOException {
		write("base", config(1, 1), 70, 30, 50);
		var other = config(1.1, 1);
		other.scoring().getOrCreateScoringParameters("person").getModes().get("car").setMonetaryDistanceRate(-0.0003);
		write("other", other, 80, 15, 55);
		assertThatThrownBy(() -> ElasticitiesAnalysis.run(directory)).hasMessageContaining("Non-uniform");
	}

	@Test
	void requiresTheContinuedBase() {
		assertThatThrownBy(() -> ElasticitiesAnalysis.run(directory)).hasMessageContaining("base");
	}

	private static Config config(double carFactor, double ptFactor) {
		Config config = ConfigUtils.createConfig();
		config.plans().setInputFile("calibrated.output_plans.xml.gz");
		config.qsim().setFlowCapFactor(0.01);
		config.qsim().setStorageCapFactor(0.01);
		var defaults = config.scoring().getOrCreateScoringParameters("default");
		defaults.getOrCreateModeParams("car").setMonetaryDistanceRate(-0.000149 * carFactor).setDailyMonetaryConstant(-4);
		defaults.getOrCreateModeParams("pt").setDailyMonetaryConstant(-2 * ptFactor);
		var person = config.scoring().getOrCreateScoringParameters("person");
		person.addModeParams(new ModeParams("car").setMonetaryDistanceRate(-0.0002 * carFactor));
		person.addModeParams(new ModeParams("pt").setDailyMonetaryConstant(-0.805866 * ptFactor));
		var goods = config.scoring().getOrCreateScoringParameters("goodsTraffic");
		goods.addModeParams(new ModeParams("car").setMonetaryDistanceRate(-0.0001 * carFactor));
		goods.addModeParams(new ModeParams("pt").setDailyMonetaryConstant(-0.5 * ptFactor));
		return config;
	}

	private void write(String name, Config config, int carYoung, int carOld, int pt) throws IOException {
		Path run = directory.resolve(name);
		Files.createDirectories(run);
		new ConfigWriter(config).write(run.resolve("example.output_config.xml").toString());
		Files.writeString(run.resolve("example.output_persons.csv"), """
			person;subpopulation;age;income;employment;economic_status;zone
			p1;person;25;1000;job_full_time;low;1
			p2;person;67;3000;retiree;high;2
			p3;person;NaN;;;;
			goods;goodsTraffic;25;1000;job_full_time;low;1
			""");
		StringBuilder trips = new StringBuilder("trip_id,person,main_mode,longest_distance_mode\n");
		appendTrips(trips, "p1", "car", carYoung);
		appendTrips(trips, "p2", "car", carOld);
		appendTrips(trips, "p1", "pt", pt);
		appendTrips(trips, "p1", "bike", 12);
		appendTrips(trips, "p2", "bike", 8);
		appendTrips(trips, "p1", "ride", 4);
		appendTrips(trips, "p2", "ride", 6);
		appendTrips(trips, "p1", "walk", 15);
		appendTrips(trips, "p2", "walk", 10);
		appendTrips(trips, "goods", "car", 50);
		appendTrips(trips, "goods", "truck", 20);
		appendTrips(trips, "p1", "truck", 2);
		trips.append("fallback,p3,,walk\nunknown,outsider,car,car\n");
		Files.writeString(run.resolve("example.output_trips.csv"), trips);
	}

	private static void appendTrips(StringBuilder trips, String person, String mode, int count) {
		for (int i = 0; i < count; i++)
			trips.append(trips.length()).append(',').append(person).append(',').append(mode).append(',').append(mode).append('\n');
	}

	private static ElasticitiesAnalysis.Row overview(ElasticitiesAnalysis.Result result, String experiment, String mode) {
		return row(result, experiment, ElasticitiesAnalysis.ALL, ElasticitiesAnalysis.ALL, mode);
	}

	private static ElasticitiesAnalysis.Row row(ElasticitiesAnalysis.Result result, String experiment, String category, String group, String mode) {
		return result.rows().stream().filter(r -> r.experiment().equals(experiment) && r.category().equals(category)
			&& r.group().equals(group) && r.mode().equals(mode)).findFirst().orElseThrow();
	}
}
*/
