package org.matsim.prepare.population;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.population.*;
import org.matsim.application.MATSimAppCommand;
import org.matsim.core.population.PersonUtils;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.population.algorithms.ParallelPersonAlgorithmUtils;
import org.matsim.core.population.algorithms.PersonAlgorithm;
import org.matsim.core.router.TripStructureUtils;
import org.matsim.prepare.RunOpenBerlinCalibration;
import picocli.CommandLine;

import java.io.IOException;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.LongAdder;

@CommandLine.Command(
	name = "activity-sampling",
	description = "Create activities by sampling from survey data"
)
public final class RunActivitySampling implements MATSimAppCommand, PersonAlgorithm {

	private static final Logger log = LogManager.getLogger(RunActivitySampling.class);

	/**
	 * Column of the person table containing the SrV 2018 household net income class (1..10), see {@link SrV18IncomeClass}.
	 */
	static final String INCOME_CLASS_COLUMN = "SrV18_income_class";

	/**
	 * Maps person index to list of activities.
	 */
	private final Map<String, List<CSVRecord>> activities = new HashMap<>();

	@CommandLine.Option(names = "--input", description = "Path to input population", required = true)
	private Path input;
	@CommandLine.Option(names = "--output", description = "Output path for population", required = true)
	private Path output;
	@CommandLine.Option(names = "--persons", description = "Path to person table", required = true)
	private Path personsPath;
	@CommandLine.Option(names = "--activities", description = "Path to activity table", required = true)
	private Path activityPath;
	@CommandLine.Option(names = "--seed", description = "Seed used to sample plans", defaultValue = "1")
	private long seed;
	@CommandLine.Option(names = "--max-trip-dist", description = "Persons whose survey day has a reported distance " +
		"over this many km (any trip, or the way to the first home activity) keep their stay-home plan. Default: no limit.")
	private double maxTripDist = Double.POSITIVE_INFINITY;

	/**
	 * Persons that kept the stay-home plan because of {@link #maxTripDist}.
	 */
	private final LongAdder keptHome = new LongAdder();

	private PopulationFactory factory;
	private PersonMatcher matcher;

	/**
	 * Default constructor. Can only be used with command line.
	 */
	public RunActivitySampling() {
	}

	/**
	 * Constructor that allows to use the run method directly and not as command.
	 */
	RunActivitySampling(PersonMatcher matcher, Map<String, List<CSVRecord>> activities, PopulationFactory factory, long seed) {
		this(matcher, activities, factory, seed, Double.POSITIVE_INFINITY);
	}

	/**
	 * As above, with the limit of {@code --max-trip-dist} in km.
	 */
	RunActivitySampling(PersonMatcher matcher, Map<String, List<CSVRecord>> activities, PopulationFactory factory, long seed, double maxTripDist) {
		this.matcher = matcher;
		this.activities.putAll(activities);
		this.factory = factory;
		this.seed = seed;
		this.maxTripDist = maxTripDist;
	}

	public static void main(String[] args) {
		new RunActivitySampling().execute(args);
	}

	/**
	 * The longest distance in km that a plan created from these activities carries in its {@code orig_dist}
	 * attributes: the longest reported trip, or the distance travelled before the first arrival home, which
	 * {@link #createPlan} puts on the first activity. Location choice places the activities by these distances.
	 */
	static double maxReportedDistance(List<CSVRecord> activities) {
		double max = 0;
		double homeDist = 0;
		boolean arrivedHome = false;

		for (int i = 0; i < activities.size(); i++) {
			CSVRecord act = activities.get(i);
			double legDist = Double.parseDouble(act.get("leg_dist"));

			if (i > 0)
				max = Math.max(max, legDist);

			if (!arrivedHome)
				homeDist += legDist;

			// as in createPlan: first and last activities that are other are home
			String type = act.get("type");
			if (type.equals("home") || (type.equals("other") && (i == 0 || i == activities.size() - 1)))
				arrivedHome = true;
		}

		return Math.max(max, homeDist);
	}

	/**
	 * Create daily plan from a list of entries.
	 */
	public static Plan createPlan(Coord homeCoord, List<CSVRecord> activities, SplittableRandom rnd, PopulationFactory factory) {
		Plan plan = factory.createPlan();

		Activity a = null;
		String lastMode = null;

		double startTime = 0;

		// Track the distance to the first home activity
		double homeDist = 0;
		boolean arrivedHome = false;

		for (int i = 0; i < activities.size(); i++) {

			CSVRecord act = activities.get(i);

			String actType = act.get("type");

			// First and last activities that are other are changed to home
			if (actType.equals("other") && (i == 0 || i == activities.size() - 1))
				actType = "home";

			int duration = (int) Double.parseDouble(act.get("duration"));

			if (actType.equals("home")) {
				a = factory.createActivityFromCoord("home", homeCoord);
			} else
				a = factory.createActivityFromLinkId(actType, Id.createLinkId("unassigned"));

			double legDuration = Double.parseDouble(act.get("leg_duration"));

			if (plan.getPlanElements().isEmpty()) {
				// Add little
				int seconds = randomizeDuration(duration, rnd);

				a.setEndTime(seconds);
				startTime += seconds;

			} else if (duration < 1440) {

				startTime += legDuration * 60;

				// Flexible modes are represented with duration
				// otherwise start and end time
				int seconds = randomizeDuration(duration, rnd);

				if (RunOpenBerlinCalibration.FLEXIBLE_ACTS.contains(actType))
					a.setMaximumDuration(seconds);
				else {
					a.setStartTime(startTime);
					a.setEndTime(startTime + seconds);
				}

				startTime += seconds;
			}

			double legDist = Double.parseDouble(act.get("leg_dist"));

			if (i > 0) {
				a.getAttributes().putAttribute("orig_dist", legDist);
				a.getAttributes().putAttribute("orig_duration", legDuration);
			}

			if (!plan.getPlanElements().isEmpty()) {
				lastMode = act.get("leg_mode");

				// other mode is initialized as walk
				if (lastMode.equals("other"))
					lastMode = "walk";

				plan.addLeg(factory.createLeg(lastMode));
			}

			if (!arrivedHome) {
				homeDist += legDist;
			}

			if (a.getType().equals("home")) {
				arrivedHome = true;
			}

			plan.addActivity(a);
		}

		// First activity contains the home distance
		Activity act = (Activity) plan.getPlanElements().get(0);
		act.getAttributes().putAttribute("orig_dist", homeDist);

		// Last activity has no end time and duration
		if (a != null) {

			if (!RunOpenBerlinCalibration.FLEXIBLE_ACTS.contains(a.getType())) {
				a.setEndTimeUndefined();
				a.setMaximumDurationUndefined();
			} else {

				// End open activities
				a.setMaximumDuration(30 * 60);
				plan.addLeg(factory.createLeg(lastMode));
				plan.addActivity(factory.createActivityFromCoord("home", homeCoord));

				//log.warn("Last activity of type {}", a.getType());
			}
		}

		return plan;
	}

	/**
	 * Read and group activities by person id.
	 */
	public static Map<String, List<CSVRecord>> readActivities(Path csv) throws IOException {

		String currentId = null;
		List<CSVRecord> current = null;
		Map<String, List<CSVRecord>> activities = new LinkedHashMap<>();
		int i = 0;


		try (CSVParser parser = CSVParser.parse(csv, StandardCharsets.UTF_8,
			CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).build())) {
			for (CSVRecord r : parser) {

				String pId = r.get("p_id");

				if (!Objects.equals(pId, currentId)) {
					if (current != null)
						activities.put(currentId, current);

					currentId = pId;
					current = new ArrayList<>();
				}

				current.add(r);
				i++;
			}
		}

		if (current != null && !current.isEmpty()) {
			activities.put(currentId, current);
		}

		log.info("Read {} activities for {} persons", i, activities.size());

		return activities;
	}

	/**
	 * Randomize the duration slightly, depending on total duration.
	 */
	static int randomizeDuration(int minutes, SplittableRandom rnd) {
		if (minutes <= 10)
			return minutes * 60;

		if (minutes <= 60)
			return minutes * 60 + rnd.nextInt(300) - 150;

		if (minutes <= 240)
			return minutes * 60 + rnd.nextInt(600) - 300;

		return minutes * 60 + rnd.nextInt(1200) - 600;
	}

	@Override
	public Integer call() throws Exception {

		Population population = PopulationUtils.readPopulation(input.toString());

		matcher = new PersonMatcher("idx", personsPath);

		activities.putAll(readActivities(activityPath));

		factory = population.getFactory();

		ParallelPersonAlgorithmUtils.run(population, 8, this);

		PopulationUtils.writePopulation(population, output.toString());

		double atHome = 0;
		for (Person person : population.getPersons().values()) {
			List<Leg> legs = TripStructureUtils.getLegs(person.getSelectedPlan());
			if (legs.isEmpty())
				atHome++;
		}

		int size = population.getPersons().size();
		double mobile = (size - atHome) / size;

		log.info("Processed {} persons, mobile persons: {}%", size, 100 * mobile);

		if (keptHome.sum() > 0)
			log.info("Of these, {} persons kept the stay-home plan, because their survey day has a reported distance over {} km",
				keptHome.sum(), maxTripDist);

		return 0;
	}

	@Override
	public void run(Person person) {

		SplittableRandom rnd = initRandomNumberGenerator(person);

		String idx = matcher.matchPerson(person, rnd);
		CSVRecord row = matcher.getPerson(idx);

		// Separate generator for the income, so that the stream used for plan creation is not affected
		copyAttributes(row, person, initRandomNumberGenerator(person).split());

		String mobile = row.get("mobile_on_day");

		// ensure mobile agents have a valid plan
		switch (mobile.toLowerCase()) {

			case "true" -> {
				List<CSVRecord> activities = this.activities.get(idx);

				if (activities == null)
					throw new AssertionError("No activities for mobile person " + idx);

				if (activities.size() == 0)
					throw new AssertionError("Activities for mobile agent can not be empty.");

				// Location choice only knows facilities inside the model area, so it puts activities beyond its reach on
				// the farthest facilities it has. Such a day is spent mostly outside the area: the person stays home.
				if (maxReportedDistance(activities) > maxTripDist) {
					keptHome.increment();
					return;
				}

				person.removePlan(person.getSelectedPlan());
				Plan plan = createPlan(Attributes.getHomeCoord(person), activities, rnd, factory);

				person.addPlan(plan);
				person.setSelectedPlan(plan);
			}

			case "false" -> {
				// Keep the stay home plan
			}

			default -> throw new AssertionError("Invalid mobile_on_day attribute " + mobile);
		}
	}

	/**
	 * Copy attributes from csv record to person.
	 *
	 * @param rnd random number generator used to sample the income within the person's income class
	 */
	public void copyAttributes(CSVRecord row, Person person, SplittableRandom rnd) {
		PersonUtils.setCarAvail(person, row.get("car_avail").equals("True") ? "always" : "never");
		PersonUtils.setLicence(person, row.get("driving_license").toLowerCase());

		// Personal equivalent income: sampled household income divided by equivalent household size
		double income = SrV18IncomeClass.fromValue(Integer.parseInt(row.get(INCOME_CLASS_COLUMN))).sample(rnd)
			/ Double.parseDouble(row.get("equivalent_size"));

		// Define a minimum income
		PersonUtils.setIncome(person, Math.max(249, (int) Math.round(income)));

		person.getAttributes().putAttribute(Attributes.BIKE_AVAIL, row.get("bike_avail").equals("True") ? "always" : "never");
		person.getAttributes().putAttribute(Attributes.PT_ABO_AVAIL, row.get("pt_abo_avail").equals("True") ? "always" : "never");

		person.getAttributes().putAttribute(Attributes.EMPLOYMENT, row.get("employment"));
		person.getAttributes().putAttribute(Attributes.RESTRICTED_MOBILITY, row.get("restricted_mobility").equals("True"));
		person.getAttributes().putAttribute(Attributes.ECONOMIC_STATUS, row.get("economic_status"));
		person.getAttributes().putAttribute(Attributes.HOUSEHOLD_SIZE, Integer.parseInt(row.get("n_persons")));
		person.getAttributes().putAttribute(Attributes.HOUSEHOLD_EQUIVALENT_SIZE, Double.parseDouble(row.get("equivalent_size")));
		person.getAttributes().putAttribute(Attributes.HOUSEHOLD_TYPE, row.get("type"));
	}

	/**
	 * Initializes random number generator with person specific seed.
	 */
	private SplittableRandom initRandomNumberGenerator(Person person) {
		BigInteger i = new BigInteger(person.getId().toString().getBytes());
		return new SplittableRandom(i.longValue() + seed);
	}

	/**
	 * Create plan for a person using given id.
	 */
	@SuppressWarnings("OverloadMethodsDeclarationOrder")
	public Plan createPlan(Coord homeCoord, String personId, SplittableRandom rnd) {
		return createPlan(homeCoord, activities.get(personId), rnd, factory);
	}

	private record Context(SplittableRandom rnd) {
	}

}
