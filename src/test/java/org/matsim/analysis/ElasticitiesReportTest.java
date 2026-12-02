//package org.matsim.analysis;
//
//import org.apache.commons.csv.CSVFormat;
//import org.apache.commons.csv.CSVRecord;
//import org.junit.jupiter.api.Test;
//import org.junit.jupiter.api.extension.RegisterExtension;
//import org.junit.jupiter.api.io.TempDir;
//import org.matsim.core.config.ConfigUtils;
//import org.matsim.core.config.ConfigWriter;
//import org.matsim.testcases.MatsimTestUtils;
//import picocli.CommandLine;
//
//import java.io.IOException;
//import java.nio.file.Files;
//import java.nio.file.Path;
//import java.util.List;
//import java.util.Map;
//
//import static org.assertj.core.api.Assertions.assertThat;
//import static org.assertj.core.api.Assertions.assertThatThrownBy;
//
//class ElasticitiesReportTest {
//
//	@RegisterExtension
//	public MatsimTestUtils utils = new MatsimTestUtils();
//
//	@TempDir
//	Path directory;
//
//	@Test
//	void standaloneCommandGeneratesDashboardFromNormallyNamedRuns() throws IOException {
//		// Retain this synthetic preview so it can be opened in SimWrapper after the test.
//		directory = Path.of(utils.getOutputDirectory());
//		Path base = write("reference run", 1, 1, 100, 36956);
//		Path car = write("cheaper driving", 0.9, 1, 110, 36956);
//		Path pt = write("cheaper transit", 1, 0.9, 100, 38088);
//		Path output = directory.resolve("comparison");
//		Files.writeString(base.resolve("dashboard-42.yaml"), "existing base dashboard");
//
//		int code = new CommandLine(new ElasticitiesAnalysis()).execute(
//			"--base", base.toString(), "--output", output.toString(), car.toString(), pt.toString());
//
//		assertThat(code).isZero();
//		Map<String, String> row = overview(output, "cheaper transit", "pt");
//		assertThat(row).containsEntry("Scenario", "PT -10%")
//			.containsEntry("Base trips", "36956").containsEntry("Trips", "38088")
//			.containsEntry("Trip change [trips]", "1132").containsEntry("Trip change [%]", "3.06")
//			.containsEntry("Cost change [%]", "-10").containsEntry("Elasticity", "-0.306");
//		assertThat(overview(output, "cheaper driving", "car")).containsEntry("Elasticity", "-1");
//		try (var files = Files.list(output)) {
//			assertThat(files.filter(p -> p.getFileName().toString().matches("dashboard-.*\\.yaml")).count()).isEqualTo(1);
//		}
//		assertThat(Files.readString(output.resolve("dashboard-1.yaml")))
//			.contains("Price elasticities", "Age", "Income", "Employment", "Economic status", "Zone", "prices.csv");
//		assertThat(Files.readString(base.resolve("dashboard-42.yaml"))).isEqualTo("existing base dashboard");
//		assertThat(car.resolve("analysis/elasticities")).doesNotExist();
//		assertThat(pt.resolve("analysis/elasticities")).doesNotExist();
//		System.out.println("Standalone elasticity dashboard preview: " + output.toAbsolutePath());
//	}
//
//	@Test
//	void distinguishesCarDistanceAndCombinedCostsAndReportsTheirValues() throws IOException {
//		Path base = write("reference", 1, 1, 1, 100, 100);
//		Path distance = write("distance only", 0.9, 1, 1, 105, 100);
//		Path cheaper = write("both cheaper", 0.9, 0.9, 1, 110, 100);
//		Path dearer = write("both dearer", 1.1, 1.1, 1, 90, 100);
//		Path daily = write("daily only", 1, 0.9, 1, 105, 100);
//		Path output = directory.resolve("comparison");
//		int code = new CommandLine(new ElasticitiesAnalysis()).execute("--base", base.toString(),
//			"--output", output.toString(), distance.toString(), cheaper.toString(), dearer.toString(), daily.toString());
//		assertThat(code).isZero();
//		assertThat(overview(output, "distance only", "car"))
//			.containsEntry("Scenario", "Car -10%").containsEntry("Elasticity", "-0.5");
//		assertThat(overview(output, "both cheaper", "car"))
//			.containsEntry("Scenario", "Car distance + daily -10%").containsEntry("Price component", "Car distance and daily")
//			.containsEntry("Cost change [%]", "-10").containsEntry("Elasticity", "-1").containsEntry("Status", "OK");
//		assertThat(overview(output, "both dearer", "car"))
//			.containsEntry("Scenario", "Car distance + daily +10%").containsEntry("Elasticity", "-1");
//		assertThat(overview(output, "daily only", "car"))
//			.containsEntry("Scenario", "Car daily -10%").containsEntry("Elasticity", "-0.5");
//		try (var csv = CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).build()
//			.parse(Files.newBufferedReader(output.resolve(ElasticitiesAnalysis.DIRECTORY).resolve("prices.csv")))) {
//			assertThat(csv.stream().filter(row -> row.get("Experiment").equals("both cheaper"))
//				.map(CSVRecord::toMap).findFirst().orElseThrow())
//				.containsEntry("Car factor", "0.9").containsEntry("Car daily factor", "0.9")
//				.containsEntry("Base car rate [EUR/km]", "-0.2").containsEntry("Car rate [EUR/km]", "-0.18")
//				.containsEntry("Base car daily constant [EUR/day]", "-4").containsEntry("Car daily constant [EUR/day]", "-3.6");
//		}
//	}
//
//	@Test
//	void doesNotAssignASingleElasticityToUnequalCarFactorsOrChangesToCarAndPt() throws IOException {
//		Path base = write("reference", 1, 1, 1, 100, 100);
//		Path unequal = write("unequal", 0.9, 0.8, 1, 110, 100);
//		Path carAndPt = write("car and pt", 0.9, 0.9, 0.9, 110, 100);
//		Path output = directory.resolve("comparison");
//		ElasticitiesAnalysis.run(output, base, List.of(unequal, carAndPt));
//		for (String experiment : List.of("unequal", "car and pt")) {
//			assertThat(overview(output, experiment, "car"))
//				.containsEntry("Status", "Multiple prices changed").containsEntry("Elasticity", "")
//				.containsEntry("Cost change [%]", "").containsEntry("Trip change [trips]", "10");
//		}
//	}
//
//	@Test
//	void discoversExistingBaseAndExperimentFolders() throws IOException {
//		write("base", 1, 1, 100, 100);
//		write("ordinary policy output", 1, 1.1, 100, 95);
//		Files.createDirectories(directory.resolve("unrelated"));
//		int code = new CommandLine(new ElasticitiesAnalysis()).execute("--output", directory.toString());
//		assertThat(code).isZero();
//		assertThat(overview(directory, "ordinary policy output", "pt"))
//			.containsEntry("Scenario", "PT +10%").containsEntry("Elasticity", "-0.5");
//	}
//
//	@Test
//	void acceptsRunsInDifferentDirectoriesWithTheSameFolderName() throws IOException {
//		Path base = write("baseline/output", 1, 1, 100, 100);
//		Path experiment = write("policy/output", 1, 0.9, 100, 105);
//		var result = ElasticitiesAnalysis.run(directory.resolve("report"), base, List.of(experiment));
//		assertThat(result.rows().stream().filter(row -> row.category().equals(ElasticitiesAnalysis.ALL)
//			&& row.mode().equals("pt")).map(ElasticitiesAnalysis.Row::experiment).toList()).doesNotHaveDuplicates();
//		assertThat(result.rows().stream().filter(row -> row.status().equals("OK") && row.mode().equals("pt"))
//			.map(ElasticitiesAnalysis.Row::trips).distinct().toList()).containsExactly(105L);
//	}
//
//	@Test
//	void rejectsRepeatedInputsInsteadOfDoubleCountingThem() throws IOException {
//		Path base = write("reference", 1, 1, 100, 100);
//		Path experiment = write("experiment", 1, 0.9, 100, 105);
//		assertThatThrownBy(() -> ElasticitiesAnalysis.run(directory.resolve("report"), base,
//			List.of(experiment, experiment))).hasMessageContaining("Duplicate run directory");
//		assertThatThrownBy(() -> ElasticitiesAnalysis.run(directory.resolve("report"), base,
//			List.of(base))).hasMessageContaining("Duplicate run directory");
//	}
//
//	@Test
//	void reportCannotOverwriteAnInputRunsDashboards() throws IOException {
//		Path base = write("reference", 1, 1, 100, 100);
//		Path experiment = write("experiment", 1, 0.9, 100, 105);
//		Files.writeString(base.resolve("dashboard-1.yaml"), "existing dashboard");
//		assertThatThrownBy(() -> ElasticitiesAnalysis.run(base, base, List.of(experiment)))
//			.hasMessageContaining("Dashboard output must differ");
//		assertThat(Files.readString(base.resolve("dashboard-1.yaml"))).isEqualTo("existing dashboard");
//	}
//
//	private Path write(String name, double carFactor, double ptFactor, int carTrips, int ptTrips) throws IOException {
//		return write(name, carFactor, 1, ptFactor, carTrips, ptTrips);
//	}
//
//	private Path write(String name, double carFactor, double carDailyFactor, double ptFactor, int carTrips, int ptTrips) throws IOException {
//		Path run = directory.resolve(name);
//		Files.createDirectories(run);
//		var config = ConfigUtils.createConfig();
//		config.plans().setInputFile("calibrated.output_plans.xml.gz");
//		config.qsim().setFlowCapFactor(0.01);
//		config.qsim().setStorageCapFactor(0.01);
//		var person = config.scoring().getOrCreateScoringParameters("person");
//		person.getOrCreateModeParams("car").setMonetaryDistanceRate(-0.0002 * carFactor).setDailyMonetaryConstant(-4 * carDailyFactor);
//		person.getOrCreateModeParams("pt").setDailyMonetaryConstant(-2 * ptFactor);
//		new ConfigWriter(config).write(run.resolve("normal.output_config.xml").toString());
//		Files.writeString(run.resolve("normal.output_persons.csv"), """
//			person;subpopulation;age;income;employment;economic_status;zone
//			p;person;25;1000;job_full_time;low;1
//			goods;goodsTraffic;;;;;
//			""");
//		Files.writeString(run.resolve("normal.output_trips.csv"), "person;main_mode\n"
//			+ "p;car\n".repeat(carTrips) + "p;pt\n".repeat(ptTrips) + "p;walk\n".repeat(3) + "goods;truck\n");
//		return run;
//	}
//
//	private static Map<String, String> overview(Path output, String experiment, String mode) throws IOException {
//		try (var csv = CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).build()
//			.parse(Files.newBufferedReader(output.resolve(ElasticitiesAnalysis.DIRECTORY).resolve("elasticities.csv")))) {
//			return csv.stream().filter(row -> row.get("Experiment").equals(experiment)
//				&& row.get("Category").equals(ElasticitiesAnalysis.ALL) && row.get("Mode").equals(mode))
//				.map(CSVRecord::toMap).findFirst().orElseThrow();
//		}
//	}
//}
