package org.matsim.run.atap;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPOutputStream;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.api.core.v01.population.Population;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.router.TripStructureUtils;
import org.matsim.core.router.util.TravelTime;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.run.atap.patched.EmulationEngine;
import se.vti.atap.matsim.PlansContainer;

/**
 * Records, per replanning, every agent whose candidate plan emulated better than its current one, admitted by ATAP's
 * selector (switched) or held. They show whether the gains ATAP predicts for the switchers are realized in the mobsim
 * (the emulation error where it matters for the decisions), and what the held improvers would have gained. On with
 * {@code atapMode.switchSplit} (default). Called by the patched {@link org.matsim.run.atap.patched.ATAPReplanning}:
 * <ul>
 * <li>{@link #record} at the end of ATAP replanning r (MATSim iteration i = r + 1; the state is the mobsim of i - 1):
 * every agent with a positive emulated gain, switched (admitted) or held (not admitted), with ATAP's own emulated scores
 * of the old and the new plan (what the selector saw), the old plan's executed score, and both plans emulated again on
 * the same state;</li>
 * <li>{@link #complete} at the end of iteration i (the new plans executed and scored): both plans emulated again, now
 * through iteration i's state, and the executed score of the plan the agent ran.</li>
 * </ul>
 * The emulations use the run's own emulators, on deep copies; the agents' plans are put back afterwards, so the
 * records don't change the run. Rows: OUTDIR/switch-split/rep.R.csv.gz.
 */
@Singleton
public final class SwitchSplit {

	private final boolean enabled;

	@Inject
	SwitchSplit(final Config config) {
		this.enabled = ConfigUtils.addOrGetModule(config, AtapModeConfigGroup.class).switchSplit;
	}

	private static final class Rec {
		Id<Person> id;
		boolean switched;
		Plan oldPlan, newPlan;
		double aOld, aNew, sOld, mOldR, mNewR;
	}

	private final List<Rec> pending = new ArrayList<>();
	private int pendingRep = -1;

	public boolean isEnabled() {
		return this.enabled;
	}

	public static Map<Id<Person>, Double> selectedScores(final Population pop) {
		final Map<Id<Person>, Double> m = new HashMap<>();
		for (Person p : pop.getPersons().values())
			if (p.getSelectedPlan() != null && p.getSelectedPlan().getScore() != null)
				m.put(p.getId(), p.getSelectedPlan().getScore());
		return m;
	}

	public synchronized void record(final int rep, final Scenario sc, final PlansContainer oldPlans,
			final PlansContainer newPlans, final Map<Id<Person>, Double> sim, final Map<Id<Person>, Double> gap,
			final Set<Id<Person>> replanners, final EmulationEngine engine,
			final Map<String, ? extends TravelTime> tt) {
		final long t0 = System.currentTimeMillis();
		this.pending.clear();
		this.pendingRep = rep;
		final Map<Id<Person>, Plan> olds = new LinkedHashMap<>(), news = new LinkedHashMap<>();
		int sw = 0;
		for (Map.Entry<Id<Person>, Double> e : gap.entrySet()) {
			if (!(e.getValue() > 1e-9))
				continue;
			final Id<Person> id = e.getKey();
			final Rec r = new Rec();
			r.id = id;
			r.switched = replanners.contains(id);
			sw += r.switched ? 1 : 0;
			final Plan o = oldPlans.getSelectedPlan(id), n = newPlans.getSelectedPlan(id);
			r.oldPlan = copy(o);
			r.newPlan = copy(n);
			r.aOld = o.getScore();
			r.aNew = n.getScore();
			final Double s = sim.get(id);
			r.sOld = s == null ? Double.NaN : s;
			this.pending.add(r);
			olds.put(id, r.oldPlan);
			news.put(id, r.newPlan);
		}
		final Map<Id<Person>, Double> mo = emulate(sc, engine, rep, olds, tt), mn = emulate(sc, engine, rep, news, tt);
		for (Rec r : this.pending) {
			r.mOldR = mo.get(r.id);
			r.mNewR = mn.get(r.id);
		}
		System.out.printf("SwitchSplit rep %d: %d with positive gain, %d switched; %.1f s%n", rep, this.pending.size(), sw,
				(System.currentTimeMillis() - t0) / 1000.0);
	}

	public synchronized void complete(final Scenario sc, final EmulationEngine engine,
			final Map<String, ? extends TravelTime> tt) {
		if (this.pending.isEmpty())
			return;
		final long t0 = System.currentTimeMillis();
		final Map<Id<Person>, Double> sim = selectedScores(sc.getPopulation());
		final Map<Id<Person>, Plan> olds = new LinkedHashMap<>(), news = new LinkedHashMap<>();
		for (Rec r : this.pending) {
			olds.put(r.id, r.oldPlan);
			news.put(r.id, r.newPlan);
		}
		final Map<Id<Person>, Double> mo = emulate(sc, engine, this.pendingRep, olds, tt),
				mn = emulate(sc, engine, this.pendingRep, news, tt);
		final File dir = new File(sc.getConfig().controller().getOutputDirectory(), "switch-split");
		dir.mkdirs();
		final File f = new File(dir, "rep." + this.pendingRep + ".csv.gz");
		try (BufferedWriter w = new BufferedWriter(new OutputStreamWriter(
				new GZIPOutputStream(new FileOutputStream(f)), StandardCharsets.UTF_8))) {
			w.write("rep,person,subpop,switched,modes_old,modes_new,a_old,a_new,s_old,m_old_r,m_new_r,s_cur,m_old_i,m_new_i\n");
			for (Rec r : this.pending) {
				final Person p = sc.getPopulation().getPersons().get(r.id);
				final Double s = sim.get(r.id);
				w.write(this.pendingRep + "," + r.id + "," + PopulationUtils.getSubpopulation(p) + "," + (r.switched ? 1 : 0)
						+ "," + modes(r.oldPlan) + "," + modes(r.newPlan) + "," + r.aOld + "," + r.aNew + "," + r.sOld + ","
						+ r.mOldR + "," + r.mNewR + "," + (s == null ? Double.NaN : s) + "," + mo.get(r.id) + ","
						+ mn.get(r.id) + "\n");
			}
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
		System.out.printf("SwitchSplit rep %d completed: %d rows to %s; %.1f s%n", this.pendingRep, this.pending.size(), f,
				(System.currentTimeMillis() - t0) / 1000.0);
		this.pending.clear();
	}

	private static Plan copy(final Plan p) {
		final Plan c = PopulationUtils.createPlan(p.getPerson());
		PopulationUtils.copyFromTo(p, c);
		return c;
	}

	/** Each plan emulated for its person on the given travel times; the persons' plans restored. */
	private static Map<Id<Person>, Double> emulate(final Scenario sc, final EmulationEngine engine, final int iteration,
			final Map<Id<Person>, Plan> plans, final Map<String, ? extends TravelTime> tt) {
		final Map<Id<Person>, Double> out = new HashMap<>();
		if (plans.isEmpty())
			return out;
		final List<Person> persons = new ArrayList<>(plans.size());
		final Map<Id<Person>, List<Plan>> saved = new HashMap<>();
		final Map<Id<Person>, Plan> savedSel = new HashMap<>();
		for (Map.Entry<Id<Person>, Plan> e : plans.entrySet()) {
			final Person p = sc.getPopulation().getPersons().get(e.getKey());
			saved.put(p.getId(), new ArrayList<>(p.getPlans()));
			savedSel.put(p.getId(), p.getSelectedPlan());
			p.getPlans().clear();
			final Plan c = copy(e.getValue());
			p.addPlan(c);
			p.setSelectedPlan(c);
			persons.add(p);
		}
		try {
			engine.emulate(persons, iteration, Collections.singletonList(tt), null, false);
		} finally {
			for (Person p : persons) {
				out.put(p.getId(), p.getSelectedPlan().getScore());
				p.getPlans().clear();
				for (Plan q : saved.get(p.getId()))
					p.addPlan(q);
				p.setSelectedPlan(savedSel.get(p.getId()));
			}
		}
		return out;
	}

	private static String modes(final Plan p) {
		final StringBuilder b = new StringBuilder();
		for (TripStructureUtils.Trip t : TripStructureUtils.getTrips(p)) {
			if (b.length() > 0)
				b.append('-');
			final List<Leg> legs = t.getLegsOnly();
			if (legs.isEmpty()) {
				b.append('?');
				continue;
			}
			final String rm = TripStructureUtils.getRoutingMode(legs.get(0));
			b.append(rm != null ? rm : legs.get(0).getMode());
		}
		return b.toString();
	}
}
