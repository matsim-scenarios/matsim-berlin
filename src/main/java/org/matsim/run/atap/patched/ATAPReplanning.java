/**
 * se.vti.atap
 * 
 * Copyright (C) 2025 by Gunnar Flötteröd (VTI, LiU).
 * 
 * VTI = Swedish National Road and Transport Institute
 * LiU = Linköping University, Sweden
 * 
 * This program is free software: you can redistribute it and/or modify it under the terms
 * of the GNU General Public License as published by the Free Software Foundation, either 
 * version 3 of the License, or (at your option) any later version.
 * 
 * This program is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 * without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU General Public License for more details.
 * 
 * You should have received a copy of the GNU General Public License along with this program.
 * If not, see <https://www.gnu.org/licenses/>. See also COPYING and WARRANTY file.
 */
package org.matsim.run.atap.patched;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.population.Person;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.controler.MatsimServices;
import org.matsim.core.controler.corelisteners.PlansReplanning;
import org.matsim.core.controler.events.AfterMobsimEvent;
import org.matsim.core.controler.events.ReplanningEvent;
import org.matsim.core.controler.listener.AfterMobsimListener;
import org.matsim.core.controler.listener.ReplanningListener;
import org.matsim.core.router.util.TravelTime;

import com.google.inject.Inject;
import com.google.inject.Key;
import com.google.inject.Provider;
import com.google.inject.Singleton;
import com.google.inject.TypeLiteral;

import org.matsim.run.atap.AtapModeConfigGroup;
import org.matsim.run.atap.SwitchSplit;
import se.vti.atap.matsim.ATAPConfigGroup;
import se.vti.atap.matsim.EventsChecker;
import se.vti.atap.matsim.LinkTravelTimeCopy;
import se.vti.atap.matsim.PlansContainer;
import se.vti.utils.misc.statisticslogging.Statistic;
import se.vti.utils.misc.statisticslogging.StatisticsWriter;
import se.vti.utils.misc.statisticslogging.TimeStampStatistic;

/**
 * Copy of {@code se.vti.atap.matsim.ATAPReplanning} from the atap contrib (matsim-libs b7d5336dafe, as released in 2027.0-PR5248). {@link
 * org.matsim.run.atap.AtapMode} binds {@link PlansReplanning} to this class in place of the contrib's; it uses the
 * copies in this package (engine, plan emulator, selector, distance).
 * <p>
 * Changes against the contrib, each marked "Change:" in the code:
 * <ul>
 * <li>The replanning counter starts at {@code controller.firstIteration}, and a run starting after iteration 0 starts
 * warm (see {@link AbstractReplannerSelector}), so that a run continued from its iteration-K plans goes on with the
 * step schedule. <b>General patch</b>.</li>
 * <li>The population distance only for the persons whose plan changed, and none when the selector switches everyone
 * anyway; time of distance and selection logged. <b>General patch</b> (speed and memory, same decisions).</li>
 * <li>{@link SwitchSplit} records of admitted and held improvers ({@code atapMode.switchSplit}). <b>Scenario-specific</b>
 * diagnostics; in the contrib, a listener hook would be the general form.</li>
 * </ul>
 *
 * @author Gunnar Flötteröd (the contrib's class)
 */
@Singleton
public final class ATAPReplanning implements PlansReplanning, ReplanningListener, AfterMobsimListener,
		org.matsim.core.controler.listener.IterationEndsListener {

	// -------------------- CONSTANTS --------------------

	@SuppressWarnings("unused")
	private final static Logger log = LogManager.getLogger(ATAPReplanning.class);

	private final ATAPConfigGroup atapConfig;

	private final Provider<EmulationEngine> emulationEngineProvider;

	private final MatsimServices services;

	private final StatisticsWriter<ATAPReplanning> statsWriter;

	private final AbstractReplannerSelector replannerSelector;

	private final Set<Id<Person>> personIds;

	private final Collection<? extends Person> persons;

	private final EmulationErrorAnalyzer emulationErrorAnalyzer;

	private final GapAnalyzer gapAnalyzer;

	private final SwitchSplit switchSplit;

	private final int firstIteration;

	// -------------------- MEMBERS --------------------

	private Integer replanIteration = null;

	private Double gap = null;

	private final LinkedList<Map<String, LinkTravelTimeCopy>> listOfMode2travelTimes = new LinkedList<>();

	// -------------------- CONSTRUCTION --------------------

	@Inject
	ATAPReplanning(final Provider<EmulationEngine> emulationEngineProvider, final MatsimServices services,
			final SwitchSplit switchSplit) {

		this.atapConfig = ConfigUtils.addOrGetModule(services.getConfig(), ATAPConfigGroup.class);
		this.emulationEngineProvider = emulationEngineProvider;
		this.services = services;
		this.switchSplit = switchSplit;

		this.personIds = services.getScenario().getPopulation().getPersons().keySet();
		this.persons = services.getScenario().getPopulation().getPersons().values();

		this.replannerSelector = AbstractReplannerSelector.newReplannerSelector(this.atapConfig);
		// Change: a run continued from its iteration-K plans (controller.firstIteration K > 0) starts the replanning
		// counter at K and warm
		this.firstIteration = services.getConfig().controller().getFirstIteration();
		this.replannerSelector.setWarmStart(this.firstIteration > 0);
		this.replannerSelector.setSeed(
				ConfigUtils.addOrGetModule(services.getConfig(), AtapModeConfigGroup.class).selectorSeed);

		this.emulationErrorAnalyzer = new EmulationErrorAnalyzer();

		final int percentileStep = 10;
		this.gapAnalyzer = new GapAnalyzer(percentileStep);

		this.statsWriter = new StatisticsWriter<>(
				new File(services.getConfig().controller().getOutputDirectory(), "ATAP.log").toString(),
				false);

		this.statsWriter.addSearchStatistic(new TimeStampStatistic<>());
		this.statsWriter.addSearchStatistic(new Statistic<>() {
			@Override
			public String label() {
				return "ReplanIteration";
			}

			@Override
			public String value(ATAPReplanning data) {
				return data.replanIteration.toString();
			}
		});
		this.statsWriter.addSearchStatistic(new Statistic<>() {
			@Override
			public String label() {
				return "MemorizedTravelTimes";
			}

			@Override
			public String value(ATAPReplanning data) {
				return Integer.toString(data.listOfMode2travelTimes.size());
			}
		});
		this.statsWriter.addSearchStatistic(new Statistic<>() {
			@Override
			public String label() {
				return "TargetReplanningRate";
			}

			@Override
			public String value(ATAPReplanning data) {
				return Statistic.toString(data.replannerSelector.getTargetReplanningRate());
			}
		});
		this.statsWriter.addSearchStatistic(new Statistic<>() {
			@Override
			public String label() {
				return "RealizedReplanningRate";
			}

			@Override
			public String value(ATAPReplanning data) {
				return Statistic.toString(data.replannerSelector.getRealizedReplanningRate());
			}
		});
		this.statsWriter.addSearchStatistic(new Statistic<>() {
			@Override
			public String label() {
				return "Gap";
			}

			@Override
			public String value(ATAPReplanning data) {
				return data.gap.toString();
			}
		});
		
		if (!this.atapConfig.getReduceLogging()) {
			this.statsWriter.addSearchStatistic(new Statistic<>() {
				@Override
				public String label() {
					return "MeanFilteredGap";
				}

				@Override
				public String value(ATAPReplanning data) {
					return Statistic.toString(data.replannerSelector.getMeanFilteredGap());
				}
			});
			this.statsWriter.addSearchStatistic(new Statistic<>() {
				@Override
				public String label() {
					return "MeanReplannerFilteredGap";
				}

				@Override
				public String value(ATAPReplanning data) {
					return Statistic.toString(data.replannerSelector.getMeanReplannerFilteredGap());
				}
			});
			this.statsWriter.addSearchStatistic(new Statistic<>() {
				@Override
				public String label() {
					return "PopMeanEmulationError";
				}

				@Override
				public String value(ATAPReplanning data) {
					return Statistic.toString(data.emulationErrorAnalyzer.getMeanError());
				}
			});
			this.statsWriter.addSearchStatistic(new Statistic<>() {
				@Override
				public String label() {
					return "PopMeanAbsEmulationError";
				}

				@Override
				public String value(ATAPReplanning data) {
					return Statistic.toString(data.emulationErrorAnalyzer.getMeanAbsError());
				}
			});

			this.statsWriter.addSearchStatistic(new Statistic<>() {
				@Override
				public String label() {
					return "MinScore";
				}

				@Override
				public String value(ATAPReplanning data) {
					return Statistic.toString(data.gapAnalyzer.getMinScore());
				}
			});
			this.statsWriter.addSearchStatistic(new Statistic<>() {
				@Override
				public String label() {
					return "MeanScore";
				}

				@Override
				public String value(ATAPReplanning data) {
					return Statistic.toString(data.gapAnalyzer.getMeanScore());
				}
			});
			this.statsWriter.addSearchStatistic(new Statistic<>() {
				@Override
				public String label() {
					return "MaxScore";
				}

				@Override
				public String value(ATAPReplanning data) {
					return Statistic.toString(data.gapAnalyzer.getMaxScore());
				}
			});
			this.statsWriter.addSearchStatistic(new Statistic<>() {
				@Override
				public String label() {
					return GapAnalyzer.createPercentileHeader(percentileStep, p -> "abs" + p + "%");
				}

				@Override
				public String value(ATAPReplanning data) {
					return data.gapAnalyzer.getAbsolutePercentiles();
				}
			});
		}		
	}

	// -------------------- INTERNALS --------------------

	private Map<String, LinkTravelTimeCopy> newFilteredTravelTimes() {
		final Map<String, LinkTravelTimeCopy> result = new LinkedHashMap<>();

		for (String mode : this.listOfMode2travelTimes.getFirst().keySet()) {
			final List<LinkTravelTimeCopy> travelTimes = new ArrayList<>(this.listOfMode2travelTimes.size());
			final List<Double> weights = new ArrayList<>(this.listOfMode2travelTimes.size());
			for (Map<String, LinkTravelTimeCopy> mode2travelTime : this.listOfMode2travelTimes) {
				travelTimes.add(mode2travelTime.get(mode));
				weights.add(1.0 / this.listOfMode2travelTimes.size());
			}
			result.put(mode, LinkTravelTimeCopy.newWeightedSum(travelTimes, weights));
		}

		return result;
	}

	// -------------------- AFTER MOBSIM LISTENER --------------------

	@Override
	public void notifyAfterMobsim(final AfterMobsimEvent event) {

		while (this.listOfMode2travelTimes.size() >= this.atapConfig.getMaxMemory()) {
			this.listOfMode2travelTimes.removeLast();
		}

		final Map<String, TravelTime> realizedMode2travelTime = event.getServices().getInjector()
				.getInstance(Key.get(new TypeLiteral<Map<String, TravelTime>>() {
				}));
		final Map<String, LinkTravelTimeCopy> newMode2travelTime = new ConcurrentHashMap<>(
				realizedMode2travelTime.size());
		for (Map.Entry<String, TravelTime> realizedEntry : realizedMode2travelTime.entrySet()) {
			newMode2travelTime.put(realizedEntry.getKey(), new LinkTravelTimeCopy(realizedEntry.getValue(),
					event.getServices().getConfig(), event.getServices().getScenario().getNetwork()));
		}
		this.listOfMode2travelTimes.addFirst(newMode2travelTime);
	}

	// -------------------- REPLANNING LISTENER --------------------

	@Override
	public void notifyReplanning(final ReplanningEvent event) {

		final int memory = this.listOfMode2travelTimes.size();

		if (this.replanIteration == null) {
			// Change: a run continued from its iteration-K plans continues the replanning counter, so that the step
			// schedule goes on (the contrib starts at 0)
			this.replanIteration = this.firstIteration;
		} else {
			this.replanIteration++;
		}

		// Change: SwitchSplit records. The executed scores of the plans the agents ran, before anything here re-emulates
		// them.
		final Map<Id<Person>, Double> splitSim = this.switchSplit.isEnabled()
				? SwitchSplit.selectedScores(this.services.getScenario().getPopulation())
				: null;

		/*
		 * (0) Extract (filtered) travel times for different purposes: population
		 * distance, replanning, emulation.
		 */

		final Map<String, LinkTravelTimeCopy> mode2filteredTravelTimes;
		if (this.listOfMode2travelTimes.size() == 1) {
			mode2filteredTravelTimes = this.listOfMode2travelTimes.getFirst();
		} else {
			// TODO speed up with a recursive formulation
			mode2filteredTravelTimes = this.newFilteredTravelTimes();
		}

		final List<Map<String, ? extends TravelTime>> listOfMode2travelTimes4emulation = Collections
				.synchronizedList(new ArrayList<>(memory));
		for (Map<String, LinkTravelTimeCopy> mode2travelTimes : this.listOfMode2travelTimes) {
			listOfMode2travelTimes4emulation.add(mode2travelTimes);
		}

		/*
		 * (1) Extract old plans and compute new plans. Evaluate both old and new plans.
		 */

		EmulationEngine.ensureOnePlanPerPersonInScenario(this.services.getScenario(), false);

		this.emulationErrorAnalyzer.setSimulatedScores(this.services.getScenario().getPopulation());
		final EventsChecker emulatedEventsChecker;
		if (this.atapConfig.getCheckEmulatedAgentsCnt() > 0) {
			emulatedEventsChecker = new EventsChecker("observedPersons.txt", false);
		} else {
			emulatedEventsChecker = null;
		}

		EmulationEngine emulationEngine = this.emulationEngineProvider.get();
		emulationEngine.emulate(this.replanIteration.intValue(), listOfMode2travelTimes4emulation, true);
		final PlansContainer oldPlans = new PlansContainer(this.services.getScenario().getPopulation());

		this.emulationErrorAnalyzer.setEmulatedScores(this.services.getScenario().getPopulation());
		if (emulatedEventsChecker != null) {
			emulatedEventsChecker.writeReport("emulatedEventsReport." + (event.getIteration() - 1) + ".txt");
		}

		final EmulationEngine replanningEngine = this.emulationEngineProvider.get();
		replanningEngine.replan(event.getIteration(), listOfMode2travelTimes4emulation, true);
		final PlansContainer newPlans = new PlansContainer(event.getServices().getScenario().getPopulation());

		/*
		 * (2) Compute intermediate statistics.
		 */

		final Map<Id<Person>, Double> personId2FilteredGap = this.personIds.stream().collect(Collectors.toMap(id -> id,
				id -> (newPlans.getSelectedPlan(id).getScore() - oldPlans.getSelectedPlan(id).getScore())));

		{
			// TODO Only for testing

			emulationEngine = this.emulationEngineProvider.get();
			oldPlans.set(this.services.getScenario().getPopulation());
			emulationEngine.emulate(this.replanIteration.intValue(),
					Collections.singletonList(this.listOfMode2travelTimes.getFirst()), false);
			this.gap = (-1.0) * this.services.getScenario().getPopulation().getPersons().values().stream()
					.mapToDouble(p -> p.getSelectedPlan().getScore()).average().getAsDouble();
			this.gapAnalyzer.registerPlansBeforeReplanning(this.services.getScenario().getPopulation());

			emulationEngine = this.emulationEngineProvider.get();
			newPlans.set(this.services.getScenario().getPopulation());
			emulationEngine.emulate(this.replanIteration.intValue(),
					Collections.singletonList(this.listOfMode2travelTimes.getFirst()), false);
			this.gap += this.services.getScenario().getPopulation().getPersons().values().stream()
					.mapToDouble(p -> p.getSelectedPlan().getScore()).average().getAsDouble();
			this.gapAnalyzer.registerPlansAfterReplanning(this.services.getScenario().getPopulation());

			if (this.gapAnalyzer.linkCntAndAbsoluteGap != null && (this.replanIteration % 100 == 0
					|| this.replanIteration == this.services.getConfig().controller().getLastIteration() - 1)) {
				this.gapAnalyzer.writeLinkCntAndAbsoluteGapScatterplot(
						new File(services.getConfig().controller().getOutputDirectory(),
								"linkCnt_vs_absGap." + this.replanIteration + ".txt").toString());
			}
		}

		/*
		 * (3) Identify re-planners.
		 */

		// Change: the distance only for the persons whose plan changed (gap > 0; BestPlanSelector keeps the old plan on
		// ties, so gap 0 means old plan = new plan, and every distance term with such a person cancels). See
		// PopulationDistance and UpperBoundReplannerSelector.
		final Set<Id<Person>> changed = personId2FilteredGap.entrySet().stream().filter(e -> e.getValue() > 0.0)
				.map(Map.Entry::getKey).collect(Collectors.toSet());
		final long selT0 = System.nanoTime();
		// Change: no distance when the selector switches everyone anyway (the first replanning without warm start); it
		// would be the largest memory peak of a run from initial plans.
		final PopulationDistance popDist = this.replannerSelector.switchesEveryoneNext() ? null
				: new PopulationDistance(oldPlans, newPlans, this.services.getScenario(), mode2filteredTravelTimes, changed);
		final long selT1 = System.nanoTime();
		this.replannerSelector.setDistanceToReplannedPopulation(popDist);

		final Set<Id<Person>> replannerIds = this.replannerSelector.selectReplanners(personId2FilteredGap,
				this.replanIteration);
		final long selT2 = System.nanoTime();
		{
			final String stats = this.replannerSelector instanceof UpperBoundReplannerSelector ub
					? String.format(", %d candidates, %d neighbour entries, %d flips", ub.lastCandidates,
							ub.lastNeighbourEntries, ub.lastFlips)
					: "";
			log.warn(String.format(
					"replanning %d: distance for %d changed persons %.1f s (%d coefficient rows), selection %.1f s%s, %d replanners",
					this.replanIteration, changed.size(), (selT1 - selT0) * 1e-9,
					popDist == null ? -1 : popDist.getPersonId2personId2aCoeff().size(), (selT2 - selT1) * 1e-9, stats,
					replannerIds.size()));
		}

		for (Person person : this.persons) {
			if (replannerIds.contains(person.getId())) {
				newPlans.set(person);
			} else {
				oldPlans.set(person);
			}
		}

		/*
		 * (4) Postprocess.
		 */

		this.emulationErrorAnalyzer.update(this.services.getScenario().getPopulation());
		this.statsWriter.writeToFile(this);

		// Change: record switchers and held improvers (SwitchSplit).
		if (splitSim != null) {
			this.switchSplit.record(this.replanIteration, this.services.getScenario(), oldPlans, newPlans, splitSim,
					personId2FilteredGap, replannerIds, this.emulationEngineProvider.get(),
					this.listOfMode2travelTimes.getFirst());
		}
	}

	// Change: after the mobsim and scoring of the iteration that ran the replanned plans, complete the SwitchSplit
	// records. listOfMode2travelTimes.getFirst() is this iteration's (added in notifyAfterMobsim).
	@Override
	public void notifyIterationEnds(final org.matsim.core.controler.events.IterationEndsEvent event) {
		if (this.switchSplit.isEnabled() && !this.listOfMode2travelTimes.isEmpty()) {
			this.switchSplit.complete(this.services.getScenario(), this.emulationEngineProvider.get(),
					this.listOfMode2travelTimes.getFirst());
		}
	}
}
