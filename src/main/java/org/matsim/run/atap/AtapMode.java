package org.matsim.run.atap;

import com.google.inject.Singleton;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.groups.ControllerConfigGroup;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.controler.Controler;
import org.matsim.core.controler.corelisteners.PlansReplanning;
import org.matsim.core.replanning.annealing.ReplanningAnnealerConfigGroup;
import org.matsim.core.router.TripRouter;
import org.matsim.dsim.DSimConfigGroup;
import org.matsim.run.atap.patched.ATAPReplanning;
import org.matsim.run.atap.patched.EmulationEngine;
import org.matsim.run.atap.patched.PlanEmulator;
import org.matsim.run.atap.patched.RouteCache;
import se.vti.atap.matsim.ATAP;
import se.vti.atap.matsim.ATAPConfigGroup;
import se.vti.emulation.EmulationConfigGroup;

import java.util.List;

import static org.matsim.core.replanning.strategies.DefaultPlanStrategiesModule.DefaultStrategy;

/**
 * Experimental: ATAP (Gunnar Flötteröd's contrib atap) in place of MATSim's plans replanning, switched on by
 * {@code --atap} of {@link org.matsim.run.OpenBerlinScenario}. ATAP makes candidate plans with the run's strategies,
 * scores them by emulating them against the state of the last mobsim, and chooses which agents switch to their
 * candidate, at a rate that decreases over the iterations. One plan per agent.
 * <p>
 * The emulators are this scenario's own: pt on the timetable the last mobsim realized, including vehicle capacity
 * ({@link RealizedTransitLegEmulator}), and the network modes driven through the last mobsim's traffic by dsim's rules
 * ({@link MarginalTrafficLegEmulator}). So the mode requires {@code controller.mobsim = dsim}.
 * <p>
 * The search: the run class's time mutation routes the trips again for the new times (TimeAllocationMutator_ReRoute);
 * it and SubtourModeChoice count as cheap strategies, with 4 emulated rounds per iteration. These and the rest of ATAP's
 * settings can be changed with {@code --config:atap.*} and {@code --config:emulation.*}.
 * <p>
 * ATAP's replanning, emulation engine and plan emulator are patched copies of the contrib's classes ({@link
 * org.matsim.run.atap.patched}), bound in place of the contrib's ({@link #patchedModule()}); each class says what it
 * copies and whether its changes are general, scenario-specific or debatable. Repair rounds, route cache, switch-split
 * records and the selector seed are {@link AtapModeConfigGroup} parameters ({@code --config:atapMode.*}); a run with
 * {@code controller.firstIteration} K &gt; 0 continues ATAP's replanning counter at K and starts warm.
 * <p>
 * The routes come from MATSim's own routers, unchanged; the pt emulator applies the mobsim's boarding rule to them.
 */
public final class AtapMode {

	private AtapMode() {
	}

	/**
	 * Called at the end of prepareConfig, before the command line's config values are applied.
	 */
	public static void prepareConfig(Config config) {
		// the annealer would rescale the strategy weights that ATAP sets
		ConfigUtils.addOrGetModule(config, ReplanningAnnealerConfigGroup.class).setActivateAnnealingModule(false);

		ATAPConfigGroup atapConfig = ConfigUtils.addOrGetModule(config, ATAPConfigGroup.class);
		for (String strategy : List.of(DefaultStrategy.SubtourModeChoice, DefaultStrategy.TimeAllocationMutator_ReRoute)) {
			atapConfig.getExpensiveStrategySet().remove(strategy);
			atapConfig.addCheapStrategy(strategy);
		}
		ConfigUtils.addOrGetModule(config, EmulationConfigGroup.class).setIterationsPerCycle(4);
		ConfigUtils.addOrGetModule(config, AtapModeConfigGroup.class);
	}

	/**
	 * Called at the end of prepareControler. ATAP sets the strategy weights from its config here, after the command
	 * line's config values have been applied.
	 */
	public static void prepareControler(Controler controler) {
		Config config = controler.getConfig();
		if (!ControllerConfigGroup.MobsimType.dsim.name().equals(config.controller().getMobsim()))
			throw new IllegalArgumentException("ATAP mode emulates the network modes by dsim's rules, but the mobsim is "
				+ config.controller().getMobsim());

		ATAP atap = createAtap(config);
		atap.configure(config);
		atap.configure(controler);
		controler.addOverridingModule(recordingModule());
		controler.addOverridingModule(patchedModule());
	}

	/**
	 * ATAP with this scenario's emulators: pt on the realized timetable, dsim's network modes through the recorded
	 * traffic. They need {@link #recordingModule()}.
	 */
	public static ATAP createAtap(Config config) {
		ATAP atap = new ATAP();
		atap.setEmulator(TransportMode.pt, RealizedTransitLegEmulator.class);
		for (String mode : ConfigUtils.addOrGetModule(config, DSimConfigGroup.class).getNetworkModes())
			atap.setEmulator(mode, MarginalTrafficLegEmulator.class);
		return atap;
	}

	/**
	 * The patched copy of ATAP's replanning (and through it the patched engine, plan emulator and selector) in place of
	 * the contrib's, overriding the binding that {@link ATAP#configure(Controler)} makes, and the trip router with the
	 * route cache (unless {@link AtapModeConfigGroup} sets no cached modes). Add it after ATAP's modules.
	 */
	public static AbstractModule patchedModule() {
		return new AbstractModule() {
			@Override
			public void install() {
				install(patchedEmulationModule());
				bind(PlansReplanning.class).to(ATAPReplanning.class);
				bind(SwitchSplit.class);
				if (RouteCache.configured(getConfig()))
					bind(TripRouter.class).toProvider(RouteCache.TripRouterProvider.class);
			}
		};
	}

	/**
	 * The patched emulation engine and plan emulator (MATSim's injector wants every class bound explicitly), without
	 * ATAP's replanning; for tools that only emulate. Needs the contrib's EmulationModule for the leg and activity
	 * emulators.
	 */
	public static AbstractModule patchedEmulationModule() {
		return new AbstractModule() {
			@Override
			public void install() {
				bind(EmulationEngine.class);
				bind(PlanEmulator.class);
				bind(RouteCache.class);
			}
		};
	}

	/**
	 * Records, in every mobsim, the state the emulators replay: the realized pt timetable and every vehicle's link
	 * traversals.
	 */
	public static AbstractModule recordingModule() {
		return new AbstractModule() {
			@Override
			public void install() {
				bind(RealizedTransitTimetable.class).in(Singleton.class);
				addEventHandlerBinding().to(RealizedTransitTimetable.class);
				addControlerListenerBinding().to(RealizedTransitTimetable.class);

				bind(MarginalTraffic.class).in(Singleton.class);
				addEventHandlerBinding().to(MarginalTraffic.class);
				addControlerListenerBinding().to(MarginalTraffic.class);
			}
		};
	}
}
