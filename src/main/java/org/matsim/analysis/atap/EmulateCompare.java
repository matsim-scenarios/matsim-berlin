package org.matsim.analysis.atap;

import com.google.inject.Key;
import com.google.inject.Provider;
import com.google.inject.TypeLiteral;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.events.handler.PersonStuckEventHandler;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.api.core.v01.population.PlanElement;
import org.matsim.application.MATSimAppCommand;
import org.matsim.application.MATSimApplication;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.controler.Controler;
import org.matsim.core.controler.listener.IterationEndsListener;
import org.matsim.core.controler.listener.IterationStartsListener;
import org.matsim.core.controler.listener.StartupListener;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.core.router.TripRouter;
import org.matsim.core.router.TripStructureUtils;
import org.matsim.core.router.util.TravelTime;
import org.matsim.core.utils.io.IOUtils;
import org.matsim.core.utils.timing.TimeInterpretation;
import org.matsim.core.utils.timing.TimeTracker;
import org.matsim.facilities.FacilitiesUtils;
import org.matsim.run.OpenBerlinScenario;
import org.matsim.run.atap.MarginalTraffic;
import org.matsim.run.atap.RealizedTransitTimetable;
import picocli.CommandLine;
import org.matsim.run.atap.patched.EmulationEngine;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * How well ATAP's emulation reproduces the mobsim: iteration 0 of the given plans in ATAP mode
 * ({@link OpenBerlinScenario} {@code --atap}), then, at the end of iteration 0, ATAP's own EmulationEngine scores the
 * same selected plans again on that iteration's state. Per person: subpopulation, trip main modes, executed score,
 * emulated score, emulated stuck, and two fingerprints of the plan (activity end times summed, car routes).
 */
@CommandLine.Command(name = "atap-emulate-compare", description = "Executed against emulated score of every person in iteration 0 of ATAP mode.")
public final class EmulateCompare implements MATSimAppCommand {

	private static final Logger log = LogManager.getLogger(EmulateCompare.class);

	@CommandLine.Option(names = "--config", required = true, description = "Run config.")
	private String configPath;

	@CommandLine.Option(names = "--plans", required = true, description = "Population whose selected plans are executed and emulated.")
	private String plans;

	@CommandLine.Option(names = "--run-output", required = true, description = "Output directory of the iteration-0 run.")
	private Path runOutput;

	@CommandLine.Option(names = "--output", required = true, description = "Per-person csv.")
	private Path output;

	@CommandLine.Option(names = "--reroute-pt", description = "Route every pt trip of the selected plans again before the " +
		"mobsim (departure times from the plan, as PlanRouter does; other trips untouched), so that routes and plan times agree.")
	private boolean reroutePt;

	@CommandLine.Option(names = "--car-trace", paramLabel = "PREFIX", description = "Write the mobsim's car events to " +
		"PREFIX-exec.csv.gz and the emulator's to PREFIX-emul.csv.gz (CarTrace).")
	private String carTrace;

	@CommandLine.Option(names = "--marginal-bench", paramLabel = "PREFIX", description = "Re-drive every car leg of the " +
		"mobsim through the others' recorded traffic and write PREFIX-legs.csv.gz and PREFIX-links.csv.gz (MarginalTraffic).")
	private String marginalBench;

	@CommandLine.Option(names = "--dump", description = "Write the usual output files at the end.")
	private boolean dump;

	@CommandLine.Unmatched
	private List<String> runArgs = new ArrayList<>();

	public static void main(String[] args) {
		new EmulateCompare().execute(args);
	}

	@Override
	public Integer call() throws Exception {
		Config config = ConfigUtils.loadConfig(configPath);
		config.plans().setInputFile(plans);
		config.controller().setOutputDirectory(runOutput.toString());
		config.controller().setLastIteration(0);
		config.controller().setWriteEventsInterval(0);
		config.controller().setWritePlansInterval(0);
		config.controller().setDumpDataAtEnd(dump);

		// further arguments, e.g. --config:..., go to the run class
		String[] args = Stream.concat(Stream.of("--atap"), runArgs.stream()).toArray(String[]::new);
		Controler controler = MATSimApplication.prepare(new OpenBerlinScenario(), config, args);

		if (reroutePt)
			controler.addControlerListener((IterationStartsListener) event -> {
				if (event.getIteration() == 0)
					reroutePt(event.getServices().getInjector().getProvider(TripRouter.class), event.getServices().getScenario(),
						TimeInterpretation.create(event.getServices().getConfig()));
			});

		if (marginalBench != null)
			controler.addControlerListener((StartupListener) event ->
				event.getServices().getInjector().getInstance(MarginalTraffic.class).setBench(marginalBench));

		final CarTrace execTrace = carTrace != null ? new CarTrace(null) : null;
		if (execTrace != null)
			controler.addOverridingModule(new AbstractModule() {
				@Override
				public void install() {
					addEventHandlerBinding().toInstance(execTrace);
				}
			});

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
			PersonStuckEventHandler stuckHandler = e -> stuck.add(e.getPersonId());
			EmulationEngine engine = event.getServices().getInjector().getInstance(EmulationEngine.class);
			CarTrace emulTrace = execTrace != null ? new CarTrace(stuck) : null;
			engine.emulate(pop.getPersons().values(), event.getIteration(), List.of(tt), emulTrace != null ? emulTrace : stuckHandler, false);
			if (execTrace != null) {
				var net = event.getServices().getScenario().getNetwork();
				execTrace.write(carTrace + "-exec.csv.gz", tt.get(TransportMode.car), net);
				emulTrace.write(carTrace + "-emul.csv.gz", tt.get(TransportMode.car), net);
			}
			log.info("realized pt emulation: {}", event.getServices().getInjector().getInstance(RealizedTransitTimetable.class).stats());
			try (BufferedWriter w = IOUtils.getBufferedWriter(output.toString())) {
				w.write("person,subpop,modes,n_trips,executed,emulated,stuck,act_end_sum,car_links\n");
				for (Person p : pop.getPersons().values()) {
					Plan plan = copies.get(p.getId());
					String modes = TripStructureUtils.getTrips(plan).stream()
						.map(t -> t.getLegsOnly().stream().map(l -> l.getMode()).filter(m -> !m.equals("walk") || t.getLegsOnly().size() == 1)
							.findFirst().orElse("walk")).collect(Collectors.joining("-"));
					w.write(p.getId() + "," + PopulationUtils.getSubpopulation(p) + "," + modes + "," + TripStructureUtils.getTrips(plan).size() + ","
						+ executed.get(p.getId()) + "," + p.getSelectedPlan().getScore() + "," + (stuck.contains(p.getId()) ? 1 : 0) + ","
						+ actEndSum(plan) + "," + carLinks(plan) + "\n");
				}
			} catch (IOException e) {
				throw new UncheckedIOException(e);
			}
		});
		controler.run();
		return 0;
	}

	/** Every pt trip of the selected plans routed again at its departure time in the plan; the other trips untouched. */
	private static void reroutePt(Provider<TripRouter> provider, Scenario scenario, TimeInterpretation ti) {
		var facilities = scenario.getActivityFacilities();
		ThreadLocal<TripRouter> routers = ThreadLocal.withInitial(() -> {
			synchronized (provider) {
				return provider.get();
			}
		});
		AtomicInteger n = new AtomicInteger();
		scenario.getPopulation().getPersons().values().parallelStream().forEach(p -> {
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
		log.info("reroute pt: {} pt trips routed again", n.get());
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
			if ("car".equals(l.getMode()) && l.getRoute() instanceof NetworkRoute r)
				n += r.getLinkIds().size() + 1000L * r.getLinkIds().stream().mapToLong(id -> id.index()).sum() % 1000003L;
		return n;
	}
}
