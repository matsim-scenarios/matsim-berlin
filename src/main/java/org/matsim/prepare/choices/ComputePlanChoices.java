package org.matsim.prepare.choices;

import com.google.inject.Injector;
import jakarta.annotation.Nullable;
import me.tongfei.progressbar.ProgressBar;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.api.core.v01.population.Population;
import org.matsim.application.MATSimAppCommand;
import org.matsim.application.analysis.population.TripAnalysis;
import org.matsim.application.options.ScenarioOptions;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.groups.PlansConfigGroup;
import org.matsim.core.config.groups.ScoringConfigGroup;
import org.matsim.core.controler.Controler;
import org.matsim.core.controler.OutputDirectoryHierarchy;
import org.matsim.core.population.PersonUtils;
import org.matsim.core.population.algorithms.ParallelPersonAlgorithmUtils;
import org.matsim.core.population.algorithms.PermissibleModesCalculator;
import org.matsim.core.population.algorithms.PersonAlgorithm;
import org.matsim.core.router.*;
import org.matsim.core.utils.timing.TimeInterpretation;
import org.matsim.modechoice.*;
import org.matsim.modechoice.constraints.RelaxedMassConservationConstraint;
import org.matsim.modechoice.estimators.DefaultLegScoreEstimator;
import org.matsim.modechoice.estimators.FixedCostsEstimator;
import org.matsim.modechoice.search.TopKChoicesGenerator;
import org.matsim.prepare.population.Attributes;
import org.matsim.pt.routes.DefaultTransitPassengerRoute;
import org.matsim.pt.transitSchedule.api.TransitSchedule;
import org.matsim.run.scoring.TransitRouteToMode;
import org.matsim.simwrapper.SimWrapperConfigGroup;
import picocli.CommandLine;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

import static org.matsim.contrib.common.conventions.vsp.SubpopulationDefaultNames.SUBPOP_PERSON;


@CommandLine.Command(
	name = "compute-plan-choices",
	description = "Computes multiple plan choices for a whole day."
)
public class ComputePlanChoices implements MATSimAppCommand, PersonAlgorithm {

	// TODO: move whole class to contrib when done, can probably go into imc
	private static final Logger log = LogManager.getLogger(ComputePlanChoices.class);
	/**
	 * Rows for the result table.
	 */
	private final Queue<List<Object>> rows = new ConcurrentLinkedQueue<>();
	private final MainModeIdentifier mmi = new DefaultAnalysisMainModeIdentifier();

	@CommandLine.Mixin
	private ScenarioOptions scenario;

	@CommandLine.Option(names = "--top-k", description = "Use top k estimates", defaultValue = "9")
	private int topK;

	@CommandLine.Option(names = "--modes", description = "Modes to include in estimation", split = ",")
	private Set<String> modes;

	@CommandLine.Option(names = "--id-filter", description = "Filter for person ids")
	private Pattern idFilter;

	@CommandLine.Option(names = "--time-util-only", description = "Reset scoring for estimation and only use time utility", defaultValue = "false")
	private boolean timeUtil;

	@CommandLine.Option(names = "--calc-scores", description = "Perform pseudo scoring for each plan", defaultValue = "false")
	private boolean calcScores;

	@CommandLine.Option(names = "--plan-candidates", description = "Method to generate plan candidates", defaultValue = "subtour")
	private PlanCandidates planCandidates = PlanCandidates.subtour;

	@CommandLine.Option(names = "--max-plan-length", description = "Maximum plan length", defaultValue = "7")
	private int maxPlanLength;

	@CommandLine.Option(names = "--output", description = "Path to output csv.", defaultValue = "plan-choices.csv")
	private Path output;

	private ThreadLocal<Ctx> thread;
	private ProgressBar pb;
	private double globalAvgIncome;
	private TransitRouteToMode ptToMode;

	/**
	 * Maximum numbers of plan options generated.
	 */
	private AtomicInteger maxK = new AtomicInteger(0);

	public static void main(String[] args) {
		new ComputePlanChoices().execute(args);
	}

	@Override
	@SuppressWarnings("JavaNCSS")
	public Integer call() throws Exception {

		if (!output.getFileName().toString().contains(".csv")) {
			log.error("Output file must be a csv file");
			return 2;
		}

		Config config = this.scenario.getConfig();
		config.controller().setOutputDirectory("choice-output");
		config.controller().setLastIteration(0);
		config.controller().setOverwriteFileSetting(OutputDirectoryHierarchy.OverwriteFileSetting.overwriteExistingFiles);

		SimWrapperConfigGroup sw = ConfigUtils.addOrGetModule(config, SimWrapperConfigGroup.class);
		sw.setDefaultDashboards(SimWrapperConfigGroup.DefaultDashboardsMode.disabled);

		if (timeUtil) {
			// TODO: Is it appropriate to limit this scoring reset to person and exclude commercial traffic?
			ScoringConfigGroup.ScoringParameterSet scoring = config.scoring().getAllScoringParameterSetsPerSubpopulation().get(SUBPOP_PERSON);
			scoring.setMarginalUtlOfWaitingPt_utils_hr(0.);
			scoring.setUtilityOfLineSwitch(0);
			scoring.getModeParams().values().forEach(m -> {
				// Only time goes into the score
				m.setMarginalUtilityOfTraveling(-scoring.getPerforming_utils_hr());
				m.setConstant(0);
				m.setMarginalUtilityOfDistance(0);
				m.setDailyMonetaryConstant(0);
				m.setMonetaryDistanceRate(0);
			});
		}

		// This method only produces two choices
		if (planCandidates == PlanCandidates.carAlternative) {
			log.info("Setting top k to 2 for car alternative");
			topK = 2;
		}

		if (idFilter != null) {
			log.info("Using person id filter: {}", idFilter);
		}

		Controler controler = this.scenario.createControler();

		controler.addOverridingModule(InformedModeChoiceModule.newBuilder()
			.withFixedCosts(FixedCostsEstimator.DailyConstant.class, "car", "pt")
			.withLegEstimator(DefaultLegScoreEstimator.class, ModeOptions.ConsiderIfCarAvailable.class, "car")
			.withLegEstimator(DefaultLegScoreEstimator.class, ModeOptions.ConsiderYesAndNo.class, "pt")
			.withLegEstimator(DefaultLegScoreEstimator.class, ModeOptions.AlwaysAvailable.class, "bike", "walk", "ride")
			.withConstraint(RelaxedMassConservationConstraint.class)
			.build());

		InformedModeChoiceConfigGroup imc = ConfigUtils.addOrGetModule(config, InformedModeChoiceConfigGroup.class);
		imc.setTopK(topK);
		imc.setModes(modes);
		imc.setConstraintCheck(InformedModeChoiceConfigGroup.ConstraintCheck.none);

		controler.run();

		Injector injector = controler.getInjector();

		Population population = controler.getScenario().getPopulation();

		thread = ThreadLocal.withInitial(() ->
			new Ctx(
				new PlanRouter(injector.getInstance(TripRouter.class),
					TimeInterpretation.create(PlansConfigGroup.ActivityDurationInterpretation.tryEndTimeThenDuration,
						PlansConfigGroup.TripDurationHandling.ignoreDelays)),
				switch (planCandidates) {
					case bestK -> new BestKPlanGenerator(topK, injector.getInstance(TopKChoicesGenerator.class));
					case diverse -> new DiversePlanGenerator(topK, injector.getInstance(TopKChoicesGenerator.class));
					case random -> new RandomPlanGenerator(topK, injector.getInstance(TopKChoicesGenerator.class));
					case carAlternative -> new ExclusiveCarPlanGenerator(injector.getInstance(TopKChoicesGenerator.class));
					case subtour -> new SubtourPlanGenerator(topK, injector.getInstance(TopKChoicesGenerator.class),
						injector.getInstance(PermissibleModesCalculator.class),
						config);
				},
				calcScores ? new PseudoScorer(injector, population) : null
			)
		);

		globalAvgIncome = population.getPersons().values().stream()
			.map(PersonUtils::getIncome)
			.filter(Objects::nonNull)
			.mapToDouble(d -> d)
			.filter(dd -> dd > 0)
			.average()
			.orElse(Double.NaN);

		ptToMode = new TransitRouteToMode(injector.getInstance(TransitSchedule.class));

		pb = new ProgressBar("Computing plan choices", population.getPersons().size());

		ParallelPersonAlgorithmUtils.run(population, Runtime.getRuntime().availableProcessors(), this);

		pb.close();

		String out = output.toString().replace(".csv", "-%s_%d.csv".formatted(planCandidates, topK));

		if (timeUtil && (planCandidates == PlanCandidates.bestK || planCandidates == PlanCandidates.diverse)) {
			out = out.replace(".csv", "-tt-only.csv");
		}

		log.info("Writing {} choices to {}", rows.size(), out);

		try (CSVPrinter csv = new CSVPrinter(Files.newBufferedWriter(Path.of(out)), CSVFormat.DEFAULT.builder().setCommentMarker('#').build())) {

			// header
			List<Object> header = new ArrayList<>();
			header.add("person");
			header.add("weight");
			header.add("income");
			header.add("util_money");
			header.add("choice");
			header.add("n_trips");

			for (int i = 1; i <= topK; i++) {

				for (String mode : modes) {
					header.add(String.format("plan_%d_%s_usage", i, mode));
					header.add(String.format("plan_%d_%s_km", i, mode));
					header.add(String.format("plan_%d_%s_hours", i, mode));
					header.add(String.format("plan_%d_%s_ride_hours", i, mode));
				}

				for (int j = 0; j < maxPlanLength; j++) {
					header.add("plan_%d_trip_%d_mode".formatted(i, j));
				}

				header.add(String.format("plan_%d_transfers", i));
				header.add(String.format("plan_%d_bus_legs", i));
				header.add(String.format("plan_%d_act_util", i));
				header.add(String.format("plan_%d_valid", i));
			}

			csv.printComment("Average global income: " + globalAvgIncome);
			csv.printComment("Max number of plan options: " + maxK.get());

			csv.printRecord(header);

			for (List<Object> row : rows) {
				csv.printRecord(row);
			}
		}


		return 0;
	}

	@Override
	public void run(Person person) {

		if (person.getAttributes().getAttribute(Attributes.REF_MODES) == null) {
			pb.step();
			return;
		}

		if (idFilter != null && !idFilter.matcher(person.getId().toString()).matches()) {
			pb.step();
			return;
		}

		Plan plan = person.getSelectedPlan();
		PlanModel model = PlanModel.newInstance(plan);

		if (model.trips() > maxPlanLength) {
			pb.step();
			return;
		}

		String refModes = (String) person.getAttributes().getAttribute(TripAnalysis.ATTR_REF_MODES);
		String[] split = refModes.strip().split("-");
		String[] currentModes = model.getCurrentModesMutable();

		if (refModes.isBlank()) {
			pb.step();
			return;
		}

		if (split.length != currentModes.length) {
			if (log.isWarnEnabled())
				log.warn("Number of trips ref/current do not match: {} / {}", Arrays.toString(split), Arrays.toString(currentModes));

			pb.step();
			return;
		}

		// Put reference modes into the current modes
		System.arraycopy(split, 0, currentModes, 0, split.length);

		Ctx ctx = thread.get();

		List<Object> row = new ArrayList<>();

		row.add(person.getAttributes().getAttribute(TripAnalysis.ATTR_REF_ID));
		row.add(person.getAttributes().getAttribute(TripAnalysis.ATTR_REF_WEIGHT));
		row.add(PersonUtils.getIncome(person));
		row.add(globalAvgIncome / PersonUtils.getIncome(person));

		// choice, always the first one
		row.add(1);
		row.add(model.trips());

		List<PlanCandidate> candidates = ctx.generator.generate(plan, model, modes);

		// skip possible error cases
		if (candidates == null) {
			pb.step();
			return;
		}

		int i = 0;
		for (PlanCandidate candidate : candidates) {

			if (i >= topK)
				break;

			// TODO: apply method might also shift times to better fit the schedule
			candidate.applyTo(plan);
			ctx.router.run(plan);
			row.addAll(convert(plan, ctx.scorer));
			// available choice
			row.add(1);
			i++;
		}

		maxK.accumulateAndGet(i, Math::max);

		for (int j = i; j < topK; j++) {
			row.addAll(convert(null, ctx.scorer));
			// not available
			row.add(0);
		}

		rows.add(row);

		pb.step();
	}

	/**
	 * Create one csv entry row for a plan.
	 */
	private List<Object> convert(@Nullable Plan plan, PseudoScorer scorer) {

		List<Object> row = new ArrayList<>();
		if (plan == null) {
			for (String ignored : modes) {
				row.addAll(List.of(0, 0, 0, 0));
			}

			for (int j = 0; j < maxPlanLength; j++) {
				row.add(-1);
			}

			row.add(0);
			row.add(0);
			row.add(0);

			return row;
		}

		AggrModeInfo info = collect(plan);

		for (String mode : modes) {
			ModeStats modeStats = info.stats.get(mode);
			row.add(modeStats.usage);
			row.add(modeStats.travelDistance / 1000);
			row.add(modeStats.travelTime / 3600);
			row.add(modeStats.rideTime / 3600);
		}

		// Fill information of used modes
		for (int j = 0; j < maxPlanLength; j++) {
			if (j < info.modes.size()) {
				row.add(info.modes.get(j));
			} else {
				row.add(-1);
			}
		}

		row.add(info.transfers);
		row.add(info.busLegs);

		if (calcScores)
			row.add(scorer.score(plan).getDouble("score"));
		else
			row.add(0);

		return row;
	}

	/**
	 * Collect aggregated mode stats.
	 */
	private AggrModeInfo collect(Plan plan) {

		List<String> usedModes = new ArrayList<>();
		Map<String, ModeStats> stats = new HashMap<>();

		List<TripStructureUtils.Trip> trips = TripStructureUtils.getTrips(plan);

		for (String mode : modes) {

			int usage = 0;
			double travelTime = 0;
			double rideTime = 0;
			double travelDistance = 0;

			for (TripStructureUtils.Trip trip : trips) {
				List<Leg> legs = trip.getLegsOnly();
				String mainMode = mmi.identifyMainMode(legs);
				if (mode.equals(mainMode)) {
					usage++;
					travelTime += legs.stream().mapToDouble(l -> l.getRoute().getTravelTime().seconds()).sum();
					travelDistance += legs.stream().mapToDouble(l -> l.getRoute().getDistance()).sum();
					rideTime += legs.stream().filter(l -> l.getMode().equals(mode))
						.mapToDouble(l -> l.getRoute().getTravelTime().seconds()).sum();

				}
			}

			stats.put(mode, new ModeStats(usage, travelTime, travelDistance, rideTime));
		}

		// Number of transfers for PT
		long transfers = 0;

		for (TripStructureUtils.Trip trip : trips) {
			String mainMode = mmi.identifyMainMode(trip.getLegsOnly());
			usedModes.add(mainMode);

			if (mainMode.equals(TransportMode.pt)) {
				long t = trip.getLegsOnly().stream().filter(l -> l.getMode().equals(TransportMode.pt)).count() - 1;

				// t should not be negative because the main mode is checked.
				if (t > 0)
					transfers += t;
			}
		}

		// Count bus usages
		long busLegs = 0;
		for (Leg leg : TripStructureUtils.getLegs(plan)) {
			if (leg.getRoute() instanceof DefaultTransitPassengerRoute pt && Objects.equals(ptToMode.getMode(pt), "bus")) {
				busLegs++;
			}
		}

		return new AggrModeInfo(usedModes, stats, transfers, busLegs);
	}

	/**
	 * Define how candidates are generated.
	 */
	public enum PlanCandidates {
		bestK, diverse, random, carAlternative, subtour
	}

	private record AggrModeInfo(List<String> modes, Map<String, ModeStats> stats, long transfers, long busLegs) {
	}

	private record ModeStats(int usage, double travelTime, double travelDistance, double rideTime) {
	}

	private record Ctx(PlanRouter router, ChoiceGenerator generator, PseudoScorer scorer) {
	}
}
