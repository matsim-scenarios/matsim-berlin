package org.matsim.prepare.choices;

import com.google.inject.Key;
import com.google.inject.TypeLiteral;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.application.MATSimApplication;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.groups.ReplanningConfigGroup;
import org.matsim.core.config.groups.VspExperimentalConfigGroup;
import org.matsim.core.controler.Controler;
import org.matsim.core.controler.OutputDirectoryHierarchy;
import org.matsim.core.controler.listener.IterationEndsListener;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.core.replanning.annealing.ReplanningAnnealerConfigGroup;
import org.matsim.core.replanning.strategies.DefaultPlanStrategiesModule;
import org.matsim.core.router.PlanRouter;
import org.matsim.core.router.TripRouter;
import org.matsim.core.router.TripStructureUtils;
import org.matsim.core.router.util.TravelTime;
import org.matsim.core.utils.io.IOUtils;
import org.matsim.core.utils.timing.TimeInterpretation;
import se.vti.atap.matsim.ATAP;
import se.vti.atap.matsim.ATAPConfigGroup;
import se.vti.emulation.EmulationConfigGroup;
import se.vti.emulation.EmulationEngine;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.*;

/**
 * Experiment code, not in the tree (2026-11-20, experiment 2026-11-20-atap-pre3-dsim-1pct). Candidate bench for the dsim
 * marginal car emulator, executed in the same run: iteration 0 runs the given plans (selected plans only, no replanning
 * ever: every strategy weight 0, KeepLastSelected 1); at its end random targets get a candidate, routed with iteration
 * 0's travel times as ATAP's candidates are (PlanRouter, the config's time interpretation):
 * <ul>
 * <li>A: persons allowed to drive (carAvail not never, hasLicense not no) without car in a 2-trip day: the all-car day;</li>
 * <li>B: the same with 4 or more trips;</li>
 * <li>D: persons whose every trip is car: the same day with fresh routes.</li>
 * </ul>
 * Both the old plan and the candidate are emulated (car, truck, freight through the recorded traffic, pt on the realized
 * timetable) on state 0; the candidate becomes the only plan; iteration 1 executes it; both are emulated again on state
 * 1. As in SwitchSplit: predicted (E_cand0 - E_old0) = interact + emu_err + real, interact = (E_cand0 - E_old0) - (E_cand1 -
 * E_old1), emu_err = E_cand1 - S1, real = S1 - E_old1. Controls: everybody else's S1 - S0 in the log.
 * <p>
 * Usage: java -cp ... CandidateBench config plans outDir out.csv.gz [n=400] [seed=4711]
 */
public final class CandidateBench {

	private static final Logger log = LogManager.getLogger(CandidateBench.class);

	public static void main(String[] args) {
		Map<String, String> opt = new HashMap<>();
		for (int i = 4; i < args.length; i++) {
			String[] kv = args[i].split("=", 2);
			opt.put(kv[0], kv[1]);
		}
		final int n = Integer.parseInt(opt.getOrDefault("n", "400"));
		final long seed = Long.parseLong(opt.getOrDefault("seed", "4711"));
		Config config = ConfigUtils.loadConfig(args[0], new ATAPConfigGroup(), new EmulationConfigGroup());
		config.plans().setInputFile(args[1]);
		config.controller().setOutputDirectory(args[2]);
		config.controller().setLastIteration(1);
		config.controller().setOverwriteFileSetting(OutputDirectoryHierarchy.OverwriteFileSetting.deleteDirectoryIfExists);
		config.controller().setWriteEventsInterval(0);
		config.controller().setWritePlansInterval(0);
		config.controller().setDumpDataAtEnd(false);
		Controler controler = MATSimApplication.prepare(new AtapNoDashboards(), config);
		config.vspExperimental().setVspDefaultsCheckingLevel(VspExperimentalConfigGroup.VspDefaultsCheckingLevel.warn);
		ConfigUtils.addOrGetModule(config, ReplanningAnnealerConfigGroup.class).setActivateAnnealingModule(false);
		Set<String> subpops = new LinkedHashSet<>();
		for (ReplanningConfigGroup.StrategySettings s : config.replanning().getStrategySettings()) {
			s.setWeight(0.0);
			subpops.add(s.getSubpopulation());
		}
		for (String sp : subpops)
			config.replanning().addStrategySettings(new ReplanningConfigGroup.StrategySettings()
				.setStrategyName(DefaultPlanStrategiesModule.DefaultSelector.KeepLastSelected).setWeight(1.0).setSubpopulation(sp));

		ATAP atap = new ATAP();
		atap.setEmulator(TransportMode.pt, RealizedTransitLegEmulator.class);
		controler.addOverridingModule(RealizedTransitTimetable.module());
		final MarginalTraffic marginal = new MarginalTraffic(controler.getScenario());
		BenchNetworkLegEmulator.MARGINAL = marginal;
		for (String m : List.of(TransportMode.car, TransportMode.truck, "freight"))
			atap.setEmulator(m, BenchNetworkLegEmulator.class);
		controler.addOverridingModule(atap.getModules()[1]); // the EmulationModule only, not ATAP's replanning
		controler.addOverridingModule(new org.matsim.core.controler.AbstractModule() {
			@Override
			public void install() {
				addEventHandlerBinding().toInstance(marginal);
				addControlerListenerBinding().toInstance(marginal);
			}
		});

		// selected plans only, and the targets
		var pop = controler.getScenario().getPopulation();
		for (Person p : pop.getPersons().values()) {
			Plan sel = p.getSelectedPlan();
			for (Plan q : new ArrayList<>(p.getPlans()))
				if (q != sel)
					p.removePlan(q);
		}
		List<Person> a = new ArrayList<>(), b = new ArrayList<>(), d = new ArrayList<>();
		for (Person p : pop.getPersons().values()) {
			if (!"person".equals(PopulationUtils.getSubpopulation(p)))
				continue;
			List<TripStructureUtils.Trip> trips = TripStructureUtils.getTrips(p.getSelectedPlan());
			if (trips.size() < 2)
				continue;
			long car = trips.stream().filter(t -> TransportMode.car.equals(TripStructureUtils.getRoutingMode(t.getLegsOnly().get(0)))).count();
			boolean allowed = !"never".equals(p.getAttributes().getAttribute("carAvail")) && !"no".equals(p.getAttributes().getAttribute("hasLicense"));
			if (car == 0 && allowed && trips.size() == 2)
				a.add(p);
			else if (car == 0 && allowed && trips.size() >= 4)
				b.add(p);
			else if (car == trips.size())
				d.add(p);
		}
		Random rnd = new Random(seed);
		Map<Person, String> group = new LinkedHashMap<>();
		for (Object[] g : new Object[][]{{"A", a}, {"B", b}, {"D", d}}) {
			@SuppressWarnings("unchecked") List<Person> l = (List<Person>) g[1];
			Collections.shuffle(l, rnd);
			for (Person p : l.subList(0, Math.min(n, l.size())))
				group.put(p, (String) g[0]);
			log.info("candidate bench group {}: {} eligible, {} drawn", g[0], l.size(), Math.min(n, l.size()));
		}

		final Map<Person, Plan> oldPlan = new HashMap<>(), cand = new HashMap<>();
		final Map<Person, double[]> rec = new HashMap<>(); // S0, Eold0, Ecand0, S1, Eold1, Ecand1, routed car s, car legs
		final Map<Id<Person>, Double> s0all = new HashMap<>();
		final String out = args[3];
		controler.addControlerListener((IterationEndsListener) event -> {
			var services = event.getServices();
			Map<String, TravelTime> tt = services.getInjector().getInstance(Key.get(new TypeLiteral<Map<String, TravelTime>>() {
			}));
			EmulationEngine engine = services.getInjector().getInstance(EmulationEngine.class);
			if (event.getIteration() == 0) {
				for (Person p : pop.getPersons().values())
					s0all.put(p.getId(), p.getSelectedPlan().getScore());
				PlanRouter router = new PlanRouter(services.getInjector().getProvider(TripRouter.class).get(), TimeInterpretation.create(config));
				for (Map.Entry<Person, String> e : group.entrySet()) {
					Person p = e.getKey();
					Plan sel = p.getSelectedPlan();
					Plan c = copy(sel);
					if (!"D".equals(e.getValue()))
						for (TripStructureUtils.Trip t : TripStructureUtils.getTrips(c)) {
							Leg leg = PopulationUtils.createLeg(TransportMode.car);
							TripStructureUtils.setRoutingMode(leg, TransportMode.car);
							TripRouter.insertTrip(c, t.getOriginActivity(), List.of(leg), t.getDestinationActivity());
						}
					router.run(c);
					double routed = 0;
					int legs = 0;
					for (Leg l : TripStructureUtils.getLegs(c))
						if (TransportMode.car.equals(l.getMode()) && l.getRoute() instanceof NetworkRoute r) {
							routed += r.getTravelTime().orElse(0);
							legs++;
						}
					oldPlan.put(p, copy(sel));
					cand.put(p, c);
					rec.put(p, new double[]{sel.getScore() == null ? Double.NaN : sel.getScore(), 0, 0, Double.NaN, 0, 0, routed, legs});
				}
				Map<Person, Double> eo = SwitchSplitBench.emulate(pop, engine, 0, oldPlan, tt), ec = SwitchSplitBench.emulate(pop, engine, 0, cand, tt);
				for (Person p : group.keySet()) {
					rec.get(p)[1] = eo.get(p);
					rec.get(p)[2] = ec.get(p);
					Plan c = copy(cand.get(p));
					Plan sel = p.getSelectedPlan();
					p.addPlan(c);
					p.setSelectedPlan(c);
					p.removePlan(sel);
				}
				log.info("candidate bench: {} candidates installed for iteration 1", group.size());
			} else {
				Map<Person, Double> eo = SwitchSplitBench.emulate(pop, engine, 1, oldPlan, tt), ec = SwitchSplitBench.emulate(pop, engine, 1, cand, tt);
				for (Person p : group.keySet()) {
					rec.get(p)[3] = p.getSelectedPlan().getScore();
					rec.get(p)[4] = eo.get(p);
					rec.get(p)[5] = ec.get(p);
				}
				double[] cs = new double[4];
				for (Person p : pop.getPersons().values()) {
					if (group.containsKey(p) || !"person".equals(PopulationUtils.getSubpopulation(p)))
						continue;
					boolean car = TripStructureUtils.getLegs(p.getSelectedPlan()).stream().anyMatch(l -> TransportMode.car.equals(l.getMode()));
					double dlt = p.getSelectedPlan().getScore() - s0all.get(p.getId());
					cs[car ? 0 : 2] += dlt;
					cs[car ? 1 : 3]++;
				}
				log.info("candidate bench controls S1 - S0: car users {} (n {}), others {} (n {})", cs[0] / cs[1], (int) cs[1], cs[2] / cs[3], (int) cs[3]);
				try (BufferedWriter w = IOUtils.getBufferedWriter(out)) {
					w.write("person,group,n_trips,modes_old,s0,e_old0,e_cand0,s1,e_old1,e_cand1,routed_car_s,car_legs\n");
					for (Map.Entry<Person, String> e : group.entrySet()) {
						double[] r = rec.get(e.getKey());
						w.write(e.getKey().getId() + "," + e.getValue() + "," + TripStructureUtils.getTrips(oldPlan.get(e.getKey())).size() + ","
							+ modes(oldPlan.get(e.getKey())));
						for (double v : r)
							w.write("," + v);
						w.write("\n");
					}
				} catch (IOException ex) {
					throw new UncheckedIOException(ex);
				}
			}
		});
		controler.run();
	}

	private static Plan copy(Plan p) {
		Plan c = PopulationUtils.createPlan(p.getPerson());
		PopulationUtils.copyFromTo(p, c);
		return c;
	}

	private static String modes(Plan p) {
		StringBuilder s = new StringBuilder();
		for (TripStructureUtils.Trip t : TripStructureUtils.getTrips(p)) {
			if (s.length() > 0)
				s.append('-');
			s.append(TripStructureUtils.getRoutingMode(t.getLegsOnly().get(0)));
		}
		return s.toString();
	}

	/** Each plan emulated for its person (plans swapped in on copies, the persons' plans restored), as in SwitchSplit. */
	static final class SwitchSplitBench {
		static Map<Person, Double> emulate(org.matsim.api.core.v01.population.Population pop, EmulationEngine engine, int iteration,
										   Map<Person, Plan> plans, Map<String, ? extends TravelTime> tt) {
			Map<Person, Double> out = new HashMap<>();
			Map<Person, List<Plan>> saved = new HashMap<>();
			Map<Person, Plan> savedSel = new HashMap<>();
			List<Person> persons = new ArrayList<>(plans.keySet());
			for (Person p : persons) {
				saved.put(p, new ArrayList<>(p.getPlans()));
				savedSel.put(p, p.getSelectedPlan());
				p.getPlans().clear();
				Plan c = copy(plans.get(p));
				p.addPlan(c);
				p.setSelectedPlan(c);
			}
			try {
				engine.emulate(persons, iteration, Collections.singletonList(tt), null, false);
			} finally {
				for (Person p : persons) {
					out.put(p, p.getSelectedPlan().getScore());
					p.getPlans().clear();
					for (Plan q : saved.get(p))
						p.addPlan(q);
					p.setSelectedPlan(savedSel.get(p));
				}
			}
			return out;
		}
	}
}
