package org.matsim.run;

import com.google.inject.Key;
import com.google.inject.multibindings.Multibinder;
import com.google.inject.name.Names;
import org.apache.commons.rng.core.source64.XoRoShiRo128PlusPlus;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.analysis.AgentWiseComparison;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.population.Person;
import org.matsim.application.MATSimAppCommand;
import org.matsim.application.MATSimApplication;
import org.matsim.contrib.emissions.OsmHbefaMapping;
import org.matsim.contrib.emissions.scenarioCheckers.Hbefa41ScenarioChecker;
import org.matsim.contrib.emissions.utils.EmissionsConfigGroup;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.groups.*;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.controler.Controler;
import org.matsim.core.population.PersonUtils;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.replanning.strategies.DefaultPlanStrategiesModule;
import org.matsim.core.router.costcalculators.TravelDisutilityFactory;
import org.matsim.core.router.util.TravelTime;
import org.matsim.core.scoring.functions.ModeUtilityParameters;
import org.matsim.core.scenario.checkers.VspScenarioCheckerImpl;
import org.matsim.dashboard.BerlinDashboardProvider;
import org.matsim.simwrapper.DashboardProvider;
import org.matsim.simwrapper.SimWrapperConfigGroup;
import org.matsim.simwrapper.SimWrapperModule;
import picocli.CommandLine;

import java.nio.file.Path;
import java.util.*;

import static org.matsim.contrib.common.conventions.vsp.SubpopulationDefaultNames.*;
import static org.matsim.core.config.groups.ReplanningConfigGroup.StrategySettings;
import static org.matsim.core.replanning.strategies.DefaultPlanStrategiesModule.DefaultStrategy;

@CommandLine.Command(header = ":: Open Berlin Scenario ::", version = OpenBerlinScenario.VERSION, mixinStandardHelpOptions = true, showDefaultValues = true)
@MATSimApplication.Analysis({AgentWiseComparison.class})
public class OpenBerlinScenario extends MATSimApplication {

	public static final String VERSION = "7.1";
	public static final String CRS = "EPSG:25832";

	private static final Logger log = LogManager.getLogger(OpenBerlinScenario.VERSION);
	private static final int TASTE_WARMUP_DRAWS = 100;
	private final double[] bikeTasteRange = {-5.0, 5.0};

	@CommandLine.Option(names = "--with-opening-times",
		description = "Give the activity types their opening times. Off by default: the per-activity typical " +
			"durations carry the schedule, so the opening times only distort it.")
	private boolean withOpeningTimes = false;

	// TODO this should go away and be part of matsim-libs
	@CommandLine.Option(names = "--agent-wise-comparison-base",
		description = "Output directory of a base run. After the run, compare the scores of this run's agents against " +
			"it, see AgentWiseComparison; results go to analysis/agent-wise-comparison.")
	private Path agentWiseComparisonBase;

	public static void main(String[] args) {
		MATSimApplication.execute(OpenBerlinScenario.class, args);
	}

	@Override
	protected Config prepareConfig(Config config) {

		// input files may live behind a login (shared-svn); see HttpAuthentication
		HttpAuthentication.installFromEnvironment();

		// ######### add config-modules and edit config ##############
		// this is not accessible via xml
		config.qsim().setUsingTravelTimeCheckInTeleportation(true);

//		score each activity against its own typical duration from the person's typicalDurations attribute; persons without
//		one (other subpopulations, populations that encode the typical duration in the activity type) use the type's.
		config.scoring().setTypicalDurationSource(ScoringConfigGroup.TypicalDurationSource.personAttribute);

		for (String subpopulation : List.of(SUBPOP_PERSON, SUBPOP_FREIGHT,  SUBPOP_GOODS, SUBPOP_COM_PERSON, SUBPOP_COM_PERSON_SERVICE)) {

			Activities.addScoringParams(config, true, withOpeningTimes, subpopulation);

			// upstream german wide freight uses SUBPOP_FREIGHT but should use SUBPOP_LONG_DISTANCE_FREIGHT medium-term
			// upstream small scale commercial traffic uses SUBPOP_GOODS
			config.replanning().addStrategySettings(
				new StrategySettings()
					.setStrategyName(DefaultPlanStrategiesModule.DefaultSelector.ChangeExpBeta)
					.setWeight(1.0)
					.setSubpopulation(subpopulation)
			);

			config.replanning().addStrategySettings(
				new ReplanningConfigGroup.StrategySettings()
					.setStrategyName( DefaultStrategy.ReRoute )
					.setWeight(0.15)
					.setSubpopulation(subpopulation)
			);
		}
		// the following are only for the person subpopulation
		config.replanning().addStrategySettings(
			new ReplanningConfigGroup.StrategySettings()
				.setStrategyName( DefaultStrategy.TimeAllocationMutator )
				.setWeight(0.15)
				.setSubpopulation(SUBPOP_PERSON)
		);

		config.replanning().addStrategySettings(
			new StrategySettings()
				.setStrategyName( DefaultStrategy.SubtourModeChoice )
				.setWeight(0.15)
				.setSubpopulation(SUBPOP_PERSON)
		);

		// Overwrite ride scoring params with values derived from the v6.4 car parameters.
		// TODO this was originally done in RideScoringParamsFromCarParams.setRideScoringParamsBasedOnCarParams(config.scoring(), 1.0), but that method use no scoring parameters per subpopulation. Can be changed later.
		Map<String, ScoringConfigGroup.ModeParams> modeParamsPerson = config.scoring().getModeParamsForSubpopulation(SUBPOP_PERSON);
			ScoringConfigGroup.ModeParams ride = modeParamsPerson.get(TransportMode.ride);
			if (ride != null) {
				ScoringConfigGroup.ModeParams car = modeParamsPerson.get(TransportMode.car);
				// RideScoringParamsFromCarParams with alpha = 1 for person subpopulation
				ride.setDailyMonetaryConstant(0.0);
				ride.setMonetaryDistanceRate(car.getMonetaryDistanceRate());
				ride.setMarginalUtilityOfDistance(2.0 * car.getMarginalUtilityOfDistance());
				ride.setMarginalUtilityOfTraveling(2.0 * car.getMarginalUtilityOfTraveling() - config.scoring().getScoringParametersOrDefault(SUBPOP_PERSON).getPerforming_utils_hr());
			}
		// Set to abort when subpops are used in config
		config.vspExperimental().setVspDefaultsCheckingLevel(VspExperimentalConfigGroup.VspDefaultsCheckingLevel.warn);

		// add this here, otherwise the config-group can not materialize
		ConfigUtils.addOrGetModule(config, EmissionsConfigGroup.class);
		ConfigUtils.addOrGetModule(config, SimWrapperConfigGroup.class);

		config.scoring().setScoringParametersAsDefaultSubpopulation(SUBPOP_PERSON);

		return config;
	}

	@Override
	protected void prepareScenario(Scenario scenario) {
		if (bikeTasteRange != null) prepareUniformBikeTastes(scenario);

		// add hbefa link attributes. Shouldn't this go upstream?
		OsmHbefaMapping.build().addHbefaMappings(scenario.getNetwork() );
		scenario.addScenarioChecker( new Hbefa41ScenarioChecker());
		scenario.addScenarioChecker( new VspScenarioCheckerImpl());
	}

	private void prepareUniformBikeTastes(Scenario scenario) {
		if (bikeTasteRange.length != 2 || !Double.isFinite(bikeTasteRange[0])
			|| !Double.isFinite(bikeTasteRange[1]) || bikeTasteRange[0] >= bikeTasteRange[1]
			|| !Double.isFinite(bikeTasteRange[1] - bikeTasteRange[0]))
			throw new IllegalArgumentException("--bike-taste-range needs finite MIN,MAX with MIN < MAX.");

		TasteVariationsConfigParameterSet taste = scenario.getConfig().scoring().getScoringParametersOrDefault(SUBPOP_PERSON).getOCreateTasteVariationsParams();
		Set<ModeUtilityParameters.Type> types = new HashSet<>(taste.getVariationsOf());
		types.add(ModeUtilityParameters.Type.constant);
		taste.setVariationsOf(types);
		Set<String> excluded = new HashSet<>(taste.getExcludeSubpopulations());
		excluded.remove(SUBPOP_PERSON);
		taste.setExcludeSubpopulations(excluded);

		int drawn = 0;
		// Match PseudoRandomScorer's global-seed initialization and generator warm-up.
		// We create the tastes new in every run. However, when we use the same seed results a
		// are still reproducible.
		SplittableRandom globalRandom = new SplittableRandom(scenario.getConfig().global().getRandomSeed());
		for (int i = 0; i < TASTE_WARMUP_DRAWS; i++) globalRandom.nextDouble();
		long globalSeed = globalRandom.nextLong();;
		for (Person person : scenario.getPopulation().getPersons().values()) {
			if (!SUBPOP_PERSON.equals(PopulationUtils.getSubpopulation(person))) continue;
			Map<String, Map<ModeUtilityParameters.Type, Double>> variations = PersonUtils.getModeTasteVariations(person);
			if (variations == null) variations = new HashMap<>();
			//restet the current taste variations
			variations.clear();
			for (String mode : List.of(TransportMode.bike)) {
				// Frozen person/mode preference: unlike a trip error, this must not depend on origin or plan.
				long personModeSeed = ((long) person.getId().toString().hashCode() << 32) | (mode.hashCode() & 0xFFFFFFFFL);
				XoRoShiRo128PlusPlus random = new XoRoShiRo128PlusPlus(globalSeed, personModeSeed);
				for (int i = 0; i < TASTE_WARMUP_DRAWS; i++) random.nextLong();
				double offset = bikeTasteRange[0] + (bikeTasteRange[1] - bikeTasteRange[0]) * random.nextDouble();
				variations.computeIfAbsent(mode, ignored -> new EnumMap<>(ModeUtilityParameters.Type.class))
					.put(ModeUtilityParameters.Type.constant, offset);
			}
			PersonUtils.setModeTasteVariations(person, variations);
			drawn++;
		}
		log.info("Assigned uniform bike constant offsets in [{}, {}) to {} person agents", bikeTasteRange[0], bikeTasteRange[1], drawn);
	}

	@Override
	protected void prepareControler(Controler controler) {
		controler.addOverridingModule(new AbstractModule() {
			@Override
			public void install() {
				addTravelTimeBinding(TransportMode.ride).to(carTravelTime());
				addTravelDisutilityFactoryBinding(TransportMode.ride).to(carTravelDisutilityFactoryKey());

				// this is not "freight" the subpopulation but "freight" the mode,
				// which is used by the upstream germany-wide freight plans, so it has
				// to be changed there if this is not desired.
				// small scale commercial traffic uses "car" and "truck"
				addTravelTimeBinding("freight").to(Key.get(TravelTime.class, Names.named(TransportMode.truck)));
				addTravelDisutilityFactoryBinding("freight").to(Key.get(TravelDisutilityFactory.class, Names.named(TransportMode.truck)));

				install(new SimWrapperModule());
				BerlinDashboardProvider dashboardProvider = new BerlinDashboardProvider();
				Multibinder.newSetBinder( binder(), DashboardProvider.class ).addBinding().toInstance( dashboardProvider );
			}
		});
	}

	@Override
	protected List<MATSimAppCommand> preparePostProcessing(Path outputFolder, String runId) {
		if (agentWiseComparisonBase == null)
			return List.of();
		return List.of(new AgentWiseComparison(agentWiseComparisonBase, outputFolder));
	}

	/**
	 * A controler for an existing scenario, set up the way {@link #prepareControler} sets up a run, but not run.
	 * Analyses that recompute parts of the score take their bindings from its injector, so that they use what the run
	 * used instead of a setup of their own that has to be kept in agreement with it.
	 */
	public static Controler prepareControlerForAnalysis(Scenario scenario) {
		Config config = scenario.getConfig();
		ConfigUtils.addOrGetModule(config, SimWrapperConfigGroup.class);
		ConfigUtils.addOrGetModule(config, PlanInheritanceConfigGroup.class);
		ConfigUtils.addOrGetModule(config, EmissionsConfigGroup.class);

		Controler controler = new Controler(scenario);
		new OpenBerlinScenario().prepareControler(controler);
		return controler;

		// yy the above has to to do with the question if the agentWiseComparison can be set up globally, or separately for
		// every scenario.  For the main user (kn), a global setup would be __far__ easier.  Discussion exists elsewhere.
	}
}
