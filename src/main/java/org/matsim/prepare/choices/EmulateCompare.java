package org.matsim.prepare.choices;

import com.google.inject.Key;
import com.google.inject.TypeLiteral;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.events.PersonStuckEvent;
import org.matsim.api.core.v01.events.handler.PersonStuckEventHandler;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.application.MATSimApplication;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.groups.VspExperimentalConfigGroup;
import org.matsim.core.controler.Controler;
import org.matsim.core.controler.OutputDirectoryHierarchy;
import org.matsim.core.controler.events.IterationEndsEvent;
import org.matsim.core.controler.listener.IterationEndsListener;
import org.matsim.core.controler.listener.IterationStartsListener;
import org.matsim.facilities.FacilitiesUtils;
import org.matsim.core.router.TripRouter;
import org.matsim.core.utils.timing.TimeInterpretation;
import org.matsim.core.utils.timing.TimeTracker;
import org.matsim.api.core.v01.population.PlanElement;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.replanning.annealing.ReplanningAnnealerConfigGroup;
import org.matsim.core.router.TripStructureUtils;
import org.matsim.core.router.util.TravelTime;
import org.matsim.core.utils.io.IOUtils;
import se.vti.atap.matsim.ATAP;
import se.vti.atap.matsim.ATAPConfigGroup;
import se.vti.emulation.EmulationConfigGroup;
import se.vti.emulation.EmulationEngine;
import se.vti.emulation.emulators.NetworkLegEmulator;
import se.vti.emulation.emulators.ScheduleBasedTransitLegEmulator;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Experiment code, not in the tree (2026-11-18, experiment 2026-11-17-atap-smoke-v8pre-1pct; ported 2026-11-20 to
 * v7.2-pre-3 dsim, experiment 2026-11-20-atap-pre3-dsim-1pct). Where ATAP's emulation
 * error on our scenario comes from: iteration 0 of the given plans in the qsim (setup as RunAtapSmoke), then at the end
 * of iteration 0 ATAP's own EmulationEngine re-scores the same selected plans with the same iteration's travel times.
 * Per person: subpopulation, trip main modes, executed score, emulated score, emulated stuck. pt=teleport compares the
 * default (teleported) pt emulation.
 * <p>
 * Usage: java -cp classes:jar org.matsim.prepare.choices.EmulateCompare config plans outDir out.csv.gz [asc.MODE=value ...] [pt=schedule|teleport|realized]
 * <p>
 * 2026-11-19 (src-realized/, classes-realized/): pt=realized emulates pt on the timetable the qsim realized in the mobsim
 * (RealizedTransitLegEmulator, RealizedTransitTimetable).
 * <p>
 * 2026-11-18: plus act_end_sum (activity end times summed) and car_links (car route fingerprint) per person.
 * <p>
 * 2026-11-18 (later): reroutePt=true routes every pt trip of the selected plans again before the iteration-0 mobsim
 * (departure times from the plan, as PlanRouter does; other trips untouched), so that routes and plan times agree;
 * with -Draptor.boardingMargin=1 and the patched SwissRailRaptorCore in front of the jar, the router no longer offers
 * vehicles that leave at the second the agent reaches the stop. dump=true writes the usual output files (legs etc.).
 */
public final class EmulateCompare {

	public static void main(String[] args) {
		Map<String, String> opt = new HashMap<>();
		for (int i = 4; i < args.length; i++) {
			String[] kv = args[i].split("=", 2);
			opt.put(kv[0], kv[1]);
		}
		Config config = ConfigUtils.loadConfig(args[0], new ATAPConfigGroup(), new EmulationConfigGroup());
		config.plans().setInputFile(args[1]);
		config.controller().setOutputDirectory(args[2]);
		config.controller().setLastIteration(0);
		config.controller().setOverwriteFileSetting(OutputDirectoryHierarchy.OverwriteFileSetting.deleteDirectoryIfExists);
		config.controller().setWriteEventsInterval(0);
		config.controller().setWritePlansInterval(0);
		config.controller().setDumpDataAtEnd("true".equals(opt.get("dump")));
		setConstants(config, opt);
		Controler controler = MATSimApplication.prepare(new AtapNoDashboards(), config);
		setConstants(config, opt);
		config.vspExperimental().setVspDefaultsCheckingLevel(VspExperimentalConfigGroup.VspDefaultsCheckingLevel.warn);
		ConfigUtils.addOrGetModule(config, ReplanningAnnealerConfigGroup.class).setActivateAnnealingModule(false);

		ATAP atap = new ATAP();
		if ("realized".equals(opt.get("pt"))) {
			// 2026-11-19: pt on the timetable the qsim realized in the last mobsim (RealizedTransitLegEmulator)
			atap.setEmulator(TransportMode.pt, RealizedTransitLegEmulator.class);
			controler.addOverridingModule(RealizedTransitTimetable.module());
		} else if (!"teleport".equals(opt.get("pt")))
			atap.setEmulator(TransportMode.pt, ScheduleBasedTransitLegEmulator.class);
		for (String m : List.of(TransportMode.truck, "freight"))
			atap.setEmulator(m, NetworkLegEmulator.class);
		// 2026-11-20 (src-bench): car=marginal drives car legs through the iteration's recorded traffic (MarginalTraffic)
		final MarginalTraffic marginal = "marginal".equals(opt.get("car")) ? new MarginalTraffic(controler.getScenario()) : null;
		if (marginal != null) {
			// 2026-11-20 (experiment 2026-11-20-atap-pre3-dsim-1pct): bench=PREFIX re-drives every recorded car leg of the
			// mobsim through the others' traffic (MarginalTraffic.BENCH), PREFIX-legs.csv.gz and PREFIX-links.csv.gz
			if (opt.containsKey("bench"))
				MarginalTraffic.BENCH = opt.get("bench");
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
		}
		atap.configure(config);
		atap.configure(controler);

		if ("true".equals(opt.get("reroutePt"))) {
			controler.addControlerListener((IterationStartsListener) event -> {
				if (event.getIteration() != 0)
					return;
				var services = event.getServices();
				var provider = services.getInjector().getProvider(TripRouter.class);
				var facilities = services.getScenario().getActivityFacilities();
				TimeInterpretation ti = TimeInterpretation.create(services.getConfig());
				ThreadLocal<TripRouter> routers = ThreadLocal.withInitial(() -> {
					synchronized (provider) {
						return provider.get();
					}
				});
				java.util.concurrent.atomic.AtomicInteger n = new java.util.concurrent.atomic.AtomicInteger();
				services.getScenario().getPopulation().getPersons().values().parallelStream().forEach(p -> {
					Plan plan = p.getSelectedPlan();
					TripRouter router = routers.get();
					TimeTracker tracker = new TimeTracker(ti);
					for (TripStructureUtils.Trip trip : TripStructureUtils.getTrips(plan)) {
						tracker.addActivity(trip.getOriginActivity());
						String mode = TripStructureUtils.getRoutingMode(trip.getLegsOnly().get(0));
						if (TransportMode.pt.equals(mode)) {
							List<? extends PlanElement> t = router.calcRoute(mode, FacilitiesUtils.toFacility(trip.getOriginActivity(), facilities),
								FacilitiesUtils.toFacility(trip.getDestinationActivity(), facilities), tracker.getTime().seconds(), p, trip.getTripAttributes());
							TripRouter.insertTrip(plan, trip.getOriginActivity(), t, trip.getDestinationActivity());
							tracker.addElements(t);
							n.incrementAndGet();
						} else {
							tracker.addElements(trip.getTripElements());
						}
					}
				});
				org.apache.logging.log4j.LogManager.getLogger(EmulateCompare.class).info("reroutePt: {} pt trips routed again, raptor.boardingMargin {}", n.get(),
					Integer.getInteger("raptor.boardingMargin", 0));
			});
		}

		if (System.getProperty("realized.debug") != null) {
			// 2026-11-19: the qsim events of the persons in -Drealized.debug=ID,ID (pt timetable debugging)
			java.util.Set<String> dbg = java.util.Set.of(System.getProperty("realized.debug").split(","));
			controler.addOverridingModule(new org.matsim.core.controler.AbstractModule() {
				@Override
				public void install() {
					addEventHandlerBinding().toInstance((org.matsim.core.events.handler.BasicEventHandler) e -> {
						if (e instanceof org.matsim.api.core.v01.events.HasPersonId hp && dbg.contains(hp.getPersonId().toString()))
							org.apache.logging.log4j.LogManager.getLogger(EmulateCompare.class).info("realized.debug qsim {}", e);
					});
				}
			});
		}
		// 2026-11-19 (src-car/): cartrace=PREFIX writes the qsim's and the emulator's car events (CarTrace)
		final CarTrace execTrace = opt.containsKey("cartrace") ? new CarTrace(null) : null;
		// 2026-11-19: fill=W, car bins nobody entered take observed neighbours within +-W bins (FilledCarTravelTime)
		final FilledCarTravelTime.Counter carCounter = opt.containsKey("fill") ? new FilledCarTravelTime.Counter(
			(int) Math.round(config.travelTimeCalculator().getTraveltimeBinSize()),
			(int) Math.ceil(config.travelTimeCalculator().getMaxTime() / config.travelTimeCalculator().getTraveltimeBinSize())) : null;
		if (carCounter != null)
			controler.addOverridingModule(new org.matsim.core.controler.AbstractModule() {
				@Override
				public void install() {
					addEventHandlerBinding().toInstance(carCounter);
				}
			});
		if (execTrace != null)
			controler.addOverridingModule(new org.matsim.core.controler.AbstractModule() {
				@Override
				public void install() {
					addEventHandlerBinding().toInstance(execTrace);
				}
			});
		String out = args[3];
		controler.addControlerListener((IterationEndsListener) event -> {
			var pop = event.getServices().getScenario().getPopulation();
			Map<Id<Person>, Double> executed = new LinkedHashMap<>();
			Map<Id<Person>, Plan> copies = new LinkedHashMap<>();
			for (Person p : pop.getPersons().values()) {
				executed.put(p.getId(), p.getSelectedPlan().getScore());
				Plan c = PopulationUtils.createPlan(p);
				PopulationUtils.copyFromTo(p.getSelectedPlan(), c);
				copies.put(p.getId(), c);
			}
			Map<String, TravelTime> tt = event.getServices().getInjector().getInstance(Key.get(new TypeLiteral<Map<String, TravelTime>>() {
			}));
			Set<Id<Person>> stuck = ConcurrentHashMap.newKeySet();
			PersonStuckEventHandler h = e -> stuck.add(e.getPersonId());
			EmulationEngine engine = event.getServices().getInjector().getInstance(EmulationEngine.class);
			final CarTrace emulTrace = execTrace != null ? new CarTrace(stuck) : null;
			Map<String, TravelTime> ttEmu = tt;
			if (carCounter != null) {
				FilledCarTravelTime f = new FilledCarTravelTime(tt.get(TransportMode.car), carCounter, Integer.parseInt(opt.get("fill")),
					event.getServices().getScenario().getNetwork());
				ttEmu = new HashMap<>(tt);
				ttEmu.put(TransportMode.car, f);
				org.apache.logging.log4j.LogManager.getLogger(EmulateCompare.class).info("fill={}: car bins observed {}, filled {}", opt.get("fill"), f.observed, f.filled);
			}
			engine.emulate(pop.getPersons().values(), event.getIteration(), List.of(ttEmu), emulTrace != null ? emulTrace : h, false);
			if (execTrace != null) {
				var net = event.getServices().getScenario().getNetwork();
				execTrace.write(opt.get("cartrace") + "-exec.csv.gz", ttEmu.get(TransportMode.car), net);
				emulTrace.write(opt.get("cartrace") + "-emul.csv.gz", ttEmu.get(TransportMode.car), net);
			}
			if ("realized".equals(opt.get("pt")))
				org.apache.logging.log4j.LogManager.getLogger(EmulateCompare.class).info("realized pt emulation: {}",
					event.getServices().getInjector().getInstance(RealizedTransitTimetable.class).stats());
			try (BufferedWriter w = IOUtils.getBufferedWriter(out)) {
				w.write("person,subpop,modes,n_trips,executed,emulated,stuck,act_end_sum,car_links\n");
				for (Person p : pop.getPersons().values()) {
					Plan plan = copies.get(p.getId());
					String modes = TripStructureUtils.getTrips(plan).stream()
						.map(t -> t.getLegsOnly().stream().map(l -> l.getMode()).filter(m -> !m.equals("walk") || t.getLegsOnly().size() == 1)
							.findFirst().orElse("walk")).collect(Collectors.joining("-"));
					Object sp = p.getAttributes().getAttribute("subpopulation");
					w.write(p.getId() + "," + sp + "," + modes + "," + TripStructureUtils.getTrips(plan).size() + "," + executed.get(p.getId())
						+ "," + p.getSelectedPlan().getScore() + "," + (stuck.contains(p.getId()) ? 1 : 0) + "," + actEndSum(plan) + "," + carLinks(plan) + "\n");
				}
			} catch (IOException e) {
				throw new UncheckedIOException(e);
			}
		});
		controler.run();
	}

	/** Fingerprints of a plan's times and car routes, to tell what changed between two states. */
	private static long actEndSum(Plan plan) {
		long sum = 0;
		for (var a : TripStructureUtils.getActivities(plan, TripStructureUtils.StageActivityHandling.ExcludeStageActivities))
			if (a.getEndTime().isDefined())
				sum += Math.round(a.getEndTime().seconds());
		return sum;
	}

	private static long carLinks(Plan plan) {
		long n = 0;
		for (var l : TripStructureUtils.getLegs(plan))
			if ("car".equals(l.getMode()) && l.getRoute() instanceof org.matsim.core.population.routes.NetworkRoute r)
				n += r.getLinkIds().size() + 1000L * r.getLinkIds().stream().mapToLong(id -> id.index()).sum() % 1000003L;
		return n;
	}

	private static void setConstants(Config config, Map<String, String> opt) {
		for (Map.Entry<String, String> e : opt.entrySet())
			if (e.getKey().startsWith("asc."))
				config.scoring().getModes().get(e.getKey().substring(4)).setConstant(Double.parseDouble(e.getValue()));
	}
}
