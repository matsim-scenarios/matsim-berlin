package org.matsim.prepare.choices;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.application.MATSimApplication;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.groups.ReplanningConfigGroup;
import org.matsim.core.config.groups.VspExperimentalConfigGroup;
import org.matsim.core.controler.Controler;
import org.matsim.core.controler.OutputDirectoryHierarchy;
import org.matsim.core.replanning.annealing.ReplanningAnnealerConfigGroup;
import org.matsim.core.replanning.strategies.DefaultPlanStrategiesModule;
import se.vti.atap.matsim.ATAP;
import se.vti.atap.matsim.ATAPConfigGroup;
import se.vti.emulation.EmulationConfigGroup;
import se.vti.emulation.emulators.NetworkLegEmulator;
import se.vti.emulation.emulators.ScheduleBasedTransitLegEmulator;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Experiment code, not in the tree (2026-11-17, experiment 2026-11-17-atap-smoke-v8pre-1pct; ported 2026-11-20 to
 * v7.2-pre-3 dsim, experiment 2026-11-20-atap-pre3-dsim-1pct: run class AtapNoDashboards, car=marginal with dsim's rules). Gunnar Flötteröd's ATAP
 * (matsim-libs contribs/atap, b7d5336dafe) on the v8-pre 1 % scenario: the colleagues' run class setup without its
 * dashboards (pre-3: AtapNoDashboards, travel time bindings only; v8-pre: UnrollPlanChoices.NoDashboards), the given plans and constants,
 * then ATAP the way its examples do it (ATAP.configure(config) reweights the run's strategies, memory 1, innovation never
 * off; ATAP.configure(controler) replaces PlansReplanning). Our additions, all on ATAP's documented interface: the
 * replanning annealer off (it would rescale ATAP's weights), pt emulated on the schedule (README), the qsim's other main
 * modes truck and freight emulated on the network like car, vsp check warn.
 * <p>
 * Usage: java -cp classes:jar org.matsim.prepare.choices.RunAtapSmoke config plans outDir lastIteration
 * [asc.MODE=value ...] [ipc=N (emulated rounds per iteration, ATAP default 10)] [pt=schedule|teleport|realized]
 * (2026-11-19, src-realized/, classes-realized/: pt=realized = pt on the timetable the qsim realized in the last mobsim)
 * [tam=reroute [tamclass=cheap]] [car=marginal (2026-11-20, src-bench)] [split=1 (2026-11-20, src-split)] [cheap=NAME,NAME (2026-11-19, src-cheap; src-mcheap has both)] (2026-11-18) [step=F] [mem=N] (2026-11-18, with -Datap.warmStart=true via JAVA_OPTS)
 */
public final class RunAtapSmoke {

	private static final Logger log = LogManager.getLogger(RunAtapSmoke.class);

	public static void main(String[] args) {
		Map<String, String> opt = new HashMap<>();
		for (int i = 4; i < args.length; i++) {
			String[] kv = args[i].split("=", 2);
			opt.put(kv[0], kv[1]);
		}
		Config config = ConfigUtils.loadConfig(args[0], new ATAPConfigGroup(), new EmulationConfigGroup());
		config.plans().setInputFile(args[1]);
		config.controller().setOutputDirectory(args[2]);
		config.controller().setLastIteration(Integer.parseInt(args[3]));
		config.controller().setOverwriteFileSetting(OutputDirectoryHierarchy.OverwriteFileSetting.deleteDirectoryIfExists);
		config.controller().setWriteEventsInterval(0);
		config.controller().setWritePlansInterval(0);
		// 2026-11-20 (pre-3, classes-v3): plans=N writes the plans every N iterations (for restart cross-checks).
		// start=K continues a run from its plans of iteration K (output plans, or ITERS/it.K): firstIteration K (MATSim
		// reseeds per iteration with seed + iteration, so the random streams match), the replanning at iteration K + 1 is
		// ATAP's replanning K (atap.replanIterationStart), and it follows the step schedule instead of switching every
		// improver (atap.warmStart), as if the run had not stopped. LASTITERATION stays the absolute last iteration.
		if (opt.containsKey("plans"))
			config.controller().setWritePlansInterval(Integer.parseInt(opt.get("plans")));
		if (opt.containsKey("start")) {
			int k = Integer.parseInt(opt.get("start"));
			config.controller().setFirstIteration(k);
			System.setProperty("atap.replanIterationStart", Integer.toString(k));
			System.setProperty("atap.warmStart", "true");
			log.info("start={}: continuing at iteration {}, ATAP replanning counter {}, warm first replanning", k, k, k);
		}
		setConstants(config, opt);

		Controler controler = MATSimApplication.prepare(new AtapNoDashboards(), config);
		setConstants(config, opt);
		config.vspExperimental().setVspDefaultsCheckingLevel(VspExperimentalConfigGroup.VspDefaultsCheckingLevel.warn);
		ConfigUtils.addOrGetModule(config, ReplanningAnnealerConfigGroup.class).setActivateAnnealingModule(false);
		if (opt.containsKey("ipc"))
			ConfigUtils.addOrGetModule(config, EmulationConfigGroup.class).setIterationsPerCycle(Integer.parseInt(opt.get("ipc")));

		// tam=reroute: the run's TimeAllocationMutator becomes TimeAllocationMutator_ReRoute (pt and car legs routed
		// again for the new times). tamclass=cheap: count it among ATAP's cheap strategies (10 emulated rounds as with
		// TimeAllocationMutator); by default ATAP counts it as expensive, which leaves one round per iteration.
		if ("reroute".equals(opt.get("tam"))) {
			for (ReplanningConfigGroup.StrategySettings s : config.replanning().getStrategySettings())
				if (DefaultPlanStrategiesModule.DefaultStrategy.TimeAllocationMutator.equals(s.getStrategyName()))
					s.setStrategyName(DefaultPlanStrategiesModule.DefaultStrategy.TimeAllocationMutator_ReRoute);
			if ("cheap".equals(opt.get("tamclass"))) {
				ATAPConfigGroup ac = ConfigUtils.addOrGetModule(config, ATAPConfigGroup.class);
				ac.getExpensiveStrategySet().remove(DefaultPlanStrategiesModule.DefaultStrategy.TimeAllocationMutator_ReRoute);
				ac.addCheapStrategy(DefaultPlanStrategiesModule.DefaultStrategy.TimeAllocationMutator_ReRoute);
			}
		}

		// 2026-11-19 (src-cheap/, classes-cheap/): cheap=NAME,NAME moves these strategies from ATAP's expensive to its cheap
		// set, so that with ipc=N they get the (N-1)/N of every emulated round that ATAP gives to cheap strategies (the
		// expensive ones keep one expected candidate per iteration). For the search test: SubtourModeChoice and
		// TimeAllocationMutator_ReRoute cheap with ipc=4.
		if (opt.containsKey("cheap")) {
			ATAPConfigGroup ac = ConfigUtils.addOrGetModule(config, ATAPConfigGroup.class);
			for (String st : opt.get("cheap").split(",")) {
				ac.getExpensiveStrategySet().remove(st);
				ac.addCheapStrategy(st);
			}
			log.info("ATAP cheap strategies {}, expensive {}", ac.getCheapStrategySet(), ac.getExpensiveStrategySet());
		}

		// step=F: ATAP's initialStepSizeFactor (target replanning rate F / sqrt(1 + k)); mem=N: maxMemory (candidates
		// scored on the last N iterations' travel times, averaged). The warm start (first replanning on the schedule
		// too) is the system property atap.warmStart of our patched AbstractReplannerSelector.
		ATAPConfigGroup atapConfig = ConfigUtils.addOrGetModule(config, ATAPConfigGroup.class);
		if (opt.containsKey("step"))
			atapConfig.setInitialStepSizeFactor(Double.parseDouble(opt.get("step")));
		if (opt.containsKey("mem"))
			atapConfig.setMaxMemory(Integer.parseInt(opt.get("mem")));
		log.info("ATAP initialStepSizeFactor {}, maxMemory {}, warm start {}", atapConfig.getInitialStepSizeFactor(),
			atapConfig.getMaxMemory(), Boolean.getBoolean("atap.warmStart"));

		ATAP atap = new ATAP();
		if ("realized".equals(opt.get("pt"))) {
			// 2026-11-19: pt on the timetable the qsim realized in the last mobsim (RealizedTransitLegEmulator)
			atap.setEmulator(TransportMode.pt, RealizedTransitLegEmulator.class);
			controler.addOverridingModule(RealizedTransitTimetable.module());
		} else if (!"teleport".equals(opt.get("pt")))
			atap.setEmulator(TransportMode.pt, ScheduleBasedTransitLegEmulator.class);
		for (String m : List.of(TransportMode.truck, "freight"))
			atap.setEmulator(m, NetworkLegEmulator.class);
		// 2026-11-20 (src-bench/): car=marginal, car legs driven through the last mobsim's recorded traffic as one more
		// vehicle (MarginalTraffic via BenchNetworkLegEmulator); the router keeps the TravelTimeCalculator's times.
		if ("marginal".equals(opt.get("car"))) {
			final MarginalTraffic marginal = new MarginalTraffic(controler.getScenario());
			atap.setEmulator(TransportMode.car, BenchNetworkLegEmulator.class);
			// 2026-11-20 (pre-3 dsim): truck and freight through the recorded traffic too (the bins overrate them by +15 / +70
			// util per agent at iteration 0 from the initial plans)
			for (String m : List.of(TransportMode.truck, "freight"))
				atap.setEmulator(m, BenchNetworkLegEmulator.class);
			BenchNetworkLegEmulator.MARGINAL = marginal;
			controler.addOverridingModule(new org.matsim.core.controler.AbstractModule() {
				@Override
				public void install() {
					addEventHandlerBinding().toInstance(marginal);
					addControlerListenerBinding().toInstance(marginal);
				}
			});
			log.info("car=marginal: car legs emulated through the recorded traffic of the last mobsim, router unchanged");
		}
		// 2026-11-20 (src-split/): split=1, the split on admitted switchers (SwitchSplit via the patched ATAPReplanning).
		// The reference is the marginal emulator: with car=marginal the run's own; otherwise MarginalTraffic is recorded
		// alongside and BenchNetworkLegEmulator (MARGINAL null = plain NetworkLegEmulator) is the run's car emulator, with
		// MARGINAL set only during SwitchSplit's own emulations.
		if ("1".equals(opt.get("split"))) {
			SwitchSplit.ENABLED = true;
			if (BenchNetworkLegEmulator.MARGINAL != null) {
				SwitchSplit.MT = BenchNetworkLegEmulator.MARGINAL;
			} else {
				final MarginalTraffic mt = new MarginalTraffic(controler.getScenario());
				atap.setEmulator(TransportMode.car, BenchNetworkLegEmulator.class);
				SwitchSplit.MT = mt;
				controler.addOverridingModule(new org.matsim.core.controler.AbstractModule() {
					@Override
					public void install() {
						addEventHandlerBinding().toInstance(mt);
						addControlerListenerBinding().toInstance(mt);
					}
				});
			}
			log.info("split=1: switch split on, reference emulator {}",
				BenchNetworkLegEmulator.MARGINAL != null ? "the run's own (marginal)" : "marginal, recorded alongside the bins");
		}
		atap.configure(config);
		for (ReplanningConfigGroup.StrategySettings s : config.replanning().getStrategySettings())
			log.info("ATAP strategy {} {} weight {}", s.getSubpopulation(), s.getStrategyName(), s.getWeight());
		log.info("Emulated rounds per iteration {}; constants {}", ConfigUtils.addOrGetModule(config, EmulationConfigGroup.class).getIterationsPerCycle(),
			List.of("car", "pt", "bike", "walk", "ride").stream().map(m -> m + " " + config.scoring().getModes().get(m).getConstant()).toList());
		atap.configure(controler);
		controler.run();
	}

	private static void setConstants(Config config, Map<String, String> opt) {
		for (Map.Entry<String, String> e : opt.entrySet())
			if (e.getKey().startsWith("asc."))
				config.scoring().getModes().get(e.getKey().substring(4)).setConstant(Double.parseDouble(e.getValue()));
	}
}
