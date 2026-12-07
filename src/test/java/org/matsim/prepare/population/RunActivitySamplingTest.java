package org.matsim.prepare.population;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.population.Activity;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.api.core.v01.population.PopulationFactory;
import org.matsim.core.population.PersonUtils;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.router.TripStructureUtils;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;

import static org.assertj.core.api.Assertions.assertThat;

class RunActivitySamplingTest {

	private static final String HEADER = "p_id,n,type,duration,leg_dist,leg_duration,leg_mode";

	/**
	 * Activity rows of one survey day: type and the distance of the trip leading to it.
	 */
	private static List<CSVRecord> day(String id, Object... typeAndDist) {
		StringBuilder csv = new StringBuilder(HEADER).append("\n");
		for (int i = 0; i < typeAndDist.length; i += 2) {
			csv.append(id).append(",").append(i / 2).append(",").append(typeAndDist[i]).append(",")
				.append(i == typeAndDist.length - 2 ? 1440 : 60).append(",").append(typeAndDist[i + 1]).append(",")
				.append(i == 0 ? 0 : 30).append(",").append(i == 0 ? "other" : "car").append("\n");
		}
		try (CSVParser p = CSVParser.parse(csv.toString(), CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).build())) {
			return p.getRecords();
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	/**
	 * The longest orig_dist of a plan created from the day, which location choice works with.
	 */
	private static double maxOrigDist(List<CSVRecord> day) {
		PopulationFactory f = PopulationUtils.getFactory();
		Plan plan = RunActivitySampling.createPlan(new Coord(0, 0), day, new SplittableRandom(1), f);
		return TripStructureUtils.getActivities(plan, TripStructureUtils.StageActivityHandling.ExcludeStageActivities).stream()
			.map(a -> (Double) a.getAttributes().getAttribute("orig_dist"))
			.filter(d -> d != null)
			.mapToDouble(Double::doubleValue).max().orElse(0);
	}

	@Test
	void maxReportedDistance() {
		Map<List<CSVRecord>, Double> days = Map.of(
			day("a", "home", 0, "work", 20, "home", 20), 20.0,
			day("b", "home", 0, "work", 200, "home", 210), 210.0,
			// starts away from home: the way home counts as a whole
			day("c", "work", 0, "shop", 80, "home", 90, "leisure", 5, "home", 5), 170.0,
			// first and last other are home
			day("d", "other", 0, "work", 100, "other", 100), 100.0,
			// never home
			day("e", "work", 0, "shop", 60, "leisure", 70), 130.0
		);

		days.forEach((day, expected) -> {
			assertThat(RunActivitySampling.maxReportedDistance(day)).isEqualTo(expected);
			assertThat(RunActivitySampling.maxReportedDistance(day)).isEqualTo(maxOrigDist(day));
		});
	}

	@Test
	void longDayKeepsStayHomePlan(@TempDir Path tmp) throws IOException {
		Path persons = tmp.resolve("persons.csv");
		String cols = "idx,region_type,gender,employment,age,mobile_on_day,car_avail,driving_license," +
			RunActivitySampling.INCOME_CLASS_COLUMN + ",equivalent_size,bike_avail,pt_abo_avail,restricted_mobility,economic_status,n_persons,type";
		Files.writeString(persons, cols + "\n" +
			"near,1,m,job_full_time,30,True,True,yes,5,1.0,True,False,False,medium,1,single\n" +
			"far,1,m,job_full_time,60,True,True,yes,5,1.0,True,False,False,medium,1,single\n");

		Map<String, List<CSVRecord>> acts = Map.of(
			"near", day("near", "home", 0, "work", 20, "home", 20),
			"far", day("far", "home", 0, "work", 200, "home", 200)
		);

		RunActivitySampling sampling = new RunActivitySampling(new PersonMatcher("idx", persons), acts,
			PopulationUtils.getFactory(), 1, 150);

		Person near = person("p30", 30);
		Person far = person("p60", 60);
		sampling.run(near);
		sampling.run(far);

		assertThat(TripStructureUtils.getLegs(near.getSelectedPlan())).hasSize(2);
		assertThat(TripStructureUtils.getLegs(far.getSelectedPlan())).isEmpty();
		assertThat(far.getSelectedPlan().getPlanElements()).hasSize(1);
		assertThat(((Activity) far.getSelectedPlan().getPlanElements().get(0)).getType()).isEqualTo("home");
	}

	private static Person person(String id, int age) {
		PopulationFactory f = PopulationUtils.getFactory();
		Person p = f.createPerson(Id.createPersonId(id));
		PersonUtils.setAge(p, age);
		PersonUtils.setSex(p, "m");
		PersonUtils.setEmployed(p, true);
		p.getAttributes().putAttribute(Attributes.RegioStaR7, 1);
		p.getAttributes().putAttribute(Attributes.HOME_X, 0.0);
		p.getAttributes().putAttribute(Attributes.HOME_Y, 0.0);
		Plan plan = f.createPlan();
		plan.addActivity(f.createActivityFromCoord("home", new Coord(0, 0)));
		p.addPlan(plan);
		p.setSelectedPlan(plan);
		return p;
	}
}
