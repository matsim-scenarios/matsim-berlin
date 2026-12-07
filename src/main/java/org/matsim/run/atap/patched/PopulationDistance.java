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

import org.matsim.dsim.DSimConfigGroup;
import se.vti.atap.matsim.ATAPConfigGroup;
import se.vti.atap.matsim.PlansContainer;
import se.vti.atap.matsim.LinkTravelTimeCopy;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;

import org.apache.logging.log4j.LogManager;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.api.core.v01.population.PlanElement;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.core.router.util.TravelTime;

/**
 * Copy of {@code se.vti.atap.matsim.PopulationDistance} from the atap contrib (matsim-libs b7d5336dafe, as released in 2027.0-PR5248), changed for this
 * package's {@link ATAPReplanning}:
 * <ul>
 * <li>Only legs of dsim's network modes count. <b>General patch</b>: the contrib counts every leg with a NetworkRoute,
 * but bike and ride are network-routed in Berlin and teleported by the mobsim, so they load no link.</li>
 * <li>Speed and memory, with the same coefficients up to summation order. <b>General patch</b>. (1) Only the given
 * persons (ATAPReplanning: those whose plan changed) get link entries: for a person whose new plan equals the old one,
 * K(x,.) and K(y,.) coincide and every aSum with that person cancels exactly. (2) Each link's entries are sorted by
 * time, and a pair is only looked at inside the window where the kernel can reach kernelThreshold (|dt| <= ~48 min
 * with half time 300 s and threshold 0.01); the kernel test itself is unchanged, so the same pairs contribute. (3) No
 * System.gc() at the end, which is a full collection of the whole heap in every replanning.</li>
 * </ul>
 *
 * @author Gunnar Flötteröd (the contrib's class)
 */
class PopulationDistance {

	// -------------------- CONSTANTS --------------------

	private final double flowCapacityFactor;
	private final double kernelHalfTime_s;
	private final double kernelThreshold;
	/** Largest |t1 - t2| for which the kernel can reach kernelThreshold, plus a margin of 1 s. */
	private final double window_s;

	// -------------------- MEMBERS --------------------

	private final ConcurrentHashMap<Id<Person>, ConcurrentHashMap<Id<Person>, Double>> personId2personId2aCoeff = new ConcurrentHashMap<>();

	private final Set<Id<Link>> consideredLinkIds;

	// -------------------- CONSTRUCTION --------------------

	PopulationDistance(final PlansContainer pop1, final PlansContainer pop2, final Scenario scenario,
			final Map<String, ? extends TravelTime> mode2travelTime) {
		this(pop1, pop2, scenario, mode2travelTime, null);
	}

	/** @param persons the persons to compute coefficients for; null: everyone (as before) */
	PopulationDistance(final PlansContainer pop1, final PlansContainer pop2, final Scenario scenario,
			final Map<String, ? extends TravelTime> mode2travelTime, final Collection<Id<Person>> persons) {
		this.flowCapacityFactor = scenario.getConfig().qsim().getFlowCapFactor();
		this.distanceModes = ConfigUtils.addOrGetModule(scenario.getConfig(), DSimConfigGroup.class).getNetworkModes();
		final ATAPConfigGroup greedoConfig = ConfigUtils.addOrGetModule(scenario.getConfig(),
				ATAPConfigGroup.class);
		this.kernelHalfTime_s = greedoConfig.getKernelHalftime_s();
		this.kernelThreshold = greedoConfig.getKernelThreshold();
		this.window_s = window(Math.log(2.0) / this.kernelHalfTime_s, this.kernelThreshold);

		this.consideredLinkIds = new LinkedHashSet<>(
				1 + (int) (greedoConfig.getLinkShareInDistance() * scenario.getNetwork().getLinks().size()));
		final List<Id<Link>> allLinkIds = new ArrayList<>(scenario.getNetwork().getLinks().keySet().stream().toList());
		Collections.shuffle(allLinkIds);
		for (int i = 0; i < greedoConfig.getLinkShareInDistance() * scenario.getNetwork().getLinks().size(); i++) {
			this.consideredLinkIds.add(allLinkIds.get(i));
		}

		final Collection<Id<Person>> personIds = persons == null ? pop1.getPersonIdView() : persons;
		final ConcurrentHashMap<Link, LinkEntry[]> link2entries1 = this.plans2linkEntries(pop1, personIds, scenario,
				mode2travelTime);
		final ConcurrentHashMap<Link, LinkEntry[]> link2entries2 = this.plans2linkEntries(pop2, personIds, scenario,
				mode2travelTime);

		this.updateCoeffsParallel(link2entries1, link2entries1, 1.0); // K(x,x) terms
		this.updateCoeffsParallel(link2entries1, link2entries2, -2.0); // K(x,y) terms
		this.updateCoeffsParallel(link2entries2, link2entries2, 1.0); // K(y,y) terms
	}

	/**
	 * The kernel exp(-x) (1 + x), x = mu |dt|, falls monotonically in |dt|; the largest |dt| where it is still >=
	 * threshold (bisection), plus 1 s. Infinite if the threshold is not positive.
	 */
	static double window(final double mu_1_s, final double threshold) {
		if (!(threshold > 0.0)) {
			return Double.POSITIVE_INFINITY;
		}
		if (threshold >= 1.0) {
			return 1.0;
		}
		double lo = 0.0, hi = 1.0;
		while (Math.exp(-hi) * (1.0 + hi) >= threshold) {
			hi *= 2.0;
		}
		for (int i = 0; i < 200; i++) {
			final double mid = 0.5 * (lo + hi);
			if (Math.exp(-mid) * (1.0 + mid) >= threshold) {
				lo = mid;
			} else {
				hi = mid;
			}
		}
		return hi / mu_1_s + 1.0;
	}

	// -------------------- INTERNALS --------------------

	private static class LinkEntry {

		final Id<Person> personId;

		final double time_s;

		LinkEntry(final Id<Person> personId, final double time_s) {
			this.personId = personId;
			this.time_s = time_s;
		}
	}

	private static final Comparator<LinkEntry> BY_TIME = Comparator.comparingDouble(e -> e.time_s);

	// Change: only legs of dsim's network modes count in the distance (bike and ride are network-routed but teleported
	// by the mobsim, so they load no link); the contrib counts every leg with a NetworkRoute.
	private final Set<String> distanceModes;

	private int noNetworkRouteWarningCnt = 0;

	private List<Leg> extractNetworkLegs(final Plan plan) {
		final List<Leg> legs = new ArrayList<>(plan.getPlanElements().size() / 2);
		for (PlanElement pE : plan.getPlanElements()) {
			if (pE instanceof Leg) {
				final Leg leg = (Leg) pE;
				if ((leg.getRoute() != null) && (leg.getRoute() instanceof NetworkRoute)) {
					if (this.distanceModes.contains(leg.getMode())) {
						legs.add(leg);
					}
				} else if (this.noNetworkRouteWarningCnt < 10) {
					LogManager.getLogger(this.getClass())
							.warn("Person " + plan.getPerson().getId() + " has a selected plan with "
									+ (leg.getRoute() == null ? "no route"
											: ("a route that is not of type NetworkRoute but "
													+ leg.getRoute().getClass().getSimpleName())));
					this.noNetworkRouteWarningCnt++;
					if (this.noNetworkRouteWarningCnt == 10) {
						LogManager.getLogger(this.getClass()).warn("Suppressing further warnings of this type.");
					}
				}
			}
		}
		return legs;
	}

	private List<Link> allRelevantLinksAsList(final NetworkRoute route, final Network network) {
		final List<Link> result = new ArrayList<>(route.getLinkIds().size() + 2);
		// route start and end leg are not included in getLinkIds()
		if (this.consideredLinkIds.contains(route.getStartLinkId())) {
			result.add(network.getLinks().get(route.getStartLinkId()));
		}
		route.getLinkIds().stream().filter(id -> this.consideredLinkIds.contains(id))
				.forEach(id -> result.add(network.getLinks().get(id)));
		if (this.consideredLinkIds.contains(route.getEndLinkId())) {
			result.add(network.getLinks().get(route.getEndLinkId()));
		}
		return result;
	}

	private ConcurrentHashMap<Link, LinkEntry[]> plans2linkEntries(final PlansContainer plans,
			final Collection<Id<Person>> personIds, final Scenario scenario,
			Map<String, ? extends TravelTime> mode2travelTime) {
		this.noNetworkRouteWarningCnt = 0;
		final Map<Link, List<LinkEntry>> tmpResult = new LinkedHashMap<>();
		for (Id<Person> personId : personIds) {
			for (Leg leg : this.extractNetworkLegs(plans.getSelectedPlan(personId))) {
				final TravelTime travelTime = mode2travelTime.get(leg.getMode());
				double time_s = leg.getDepartureTime().seconds();
				for (Link link : this.allRelevantLinksAsList((NetworkRoute) leg.getRoute(), scenario.getNetwork())) {
					tmpResult.computeIfAbsent(link, l -> new ArrayList<>()).add(new LinkEntry(personId, time_s));
					time_s += travelTime.getLinkTravelTime(link, time_s, null, null);
				}
			}
		}

		final ConcurrentHashMap<Link, LinkEntry[]> result = new ConcurrentHashMap<>();
		for (Map.Entry<Link, List<LinkEntry>> e : tmpResult.entrySet()) {
			final LinkEntry[] a = e.getValue().toArray(new LinkEntry[0]);
			Arrays.sort(a, BY_TIME); // stable: equal times keep their order
			result.put(e.getKey(), a);
		}
		return result;
	}

	private class JobProcessor implements Runnable {

		private final BlockingQueue<Job> allJobs;
		private final double fact;
		private final ConcurrentHashMap<Link, LinkEntry[]> link2entries2;

		JobProcessor(BlockingQueue<Job> allJobs, double fact, ConcurrentHashMap<Link, LinkEntry[]> link2entries2) {
			this.allJobs = allJobs;
			this.fact = fact;
			this.link2entries2 = link2entries2;
		}

		@Override
		public void run() {
			try {
				while (true) {
					Job job = this.allJobs.take();
					if (job == Job.TERMINATE) {
						break;
					}
					this.process(job);
				}
			} catch (InterruptedException e) {
				throw new RuntimeException(e);
			}
		}

		void process(Job job) {
			final Link link = job.link;

			final double flowCap_veh_s = flowCapacityFactor * link.getCapacity() / link.getCapacityPeriod();
			final double kernelMu_1_s = Math.log(2.0) / kernelHalfTime_s;
			final double linkFact = this.fact * kernelMu_1_s / flowCap_veh_s;

			final LinkEntry[] entries1 = job.entries;
			final LinkEntry[] entries2 = this.link2entries2.get(link);
			if (entries1.length > 0 && entries2 != null && entries2.length > 0) {
				// both sorted by time: the entries2 inside [t1 - window, t1 + window] form a window that only moves forward
				int lo = 0;
				for (LinkEntry entry1 : entries1) {
					while (lo < entries2.length && entries2[lo].time_s < entry1.time_s - window_s) {
						lo++;
					}
					for (int j = lo; j < entries2.length && entries2[j].time_s <= entry1.time_s + window_s; j++) {
						final LinkEntry entry2 = entries2[j];
						final double muTimesDelta = kernelMu_1_s * Math.abs(entry1.time_s - entry2.time_s);
						final double kernel = Math.exp(-muTimesDelta) * (1.0 + muTimesDelta);
						if (kernel >= kernelThreshold) {
							final double addend = linkFact * kernel;
							personId2personId2aCoeff.computeIfAbsent(entry1.personId, id -> new ConcurrentHashMap<>())
									.compute(entry2.personId, (id, coeff) -> coeff == null ? addend : coeff + addend);
						}
					}
				}
			}
		}

	}

	private static class Job {

		static Job TERMINATE = new Job(null, null);

		private final Link link;
		private final LinkEntry[] entries;

		Job(final Link link, final LinkEntry[] entries) {
			this.link = link;
			this.entries = entries;
		}

	}

	private void updateCoeffsParallel(final ConcurrentHashMap<Link, LinkEntry[]> link2entries1,
			final ConcurrentHashMap<Link, LinkEntry[]> link2entries2, final double fact) {

		final int threadCnt = Runtime.getRuntime().availableProcessors();
		final BlockingQueue<Job> jobQueue = new LinkedBlockingQueue<>(100 * threadCnt);
		final List<Thread> threads = new ArrayList<>();

		try {
			for (int i = 0; i < threadCnt; i++) {
				final JobProcessor jobProcessor = new JobProcessor(jobQueue, fact, link2entries2);
				final Thread thread = new Thread(jobProcessor);
				threads.add(thread);
				thread.start();
			}
			for (Map.Entry<Link, LinkEntry[]> e : link2entries1.entrySet()) {
				jobQueue.put(new Job(e.getKey(), e.getValue()));
			}
			for (int i = 0; i < threads.size(); i++) {
				jobQueue.put(Job.TERMINATE);
			}
			for (Thread thread : threads) {
				thread.join();
			}
		} catch (InterruptedException e) {
			throw new RuntimeException(e);
		}
	}

	ConcurrentHashMap<Id<Person>, ConcurrentHashMap<Id<Person>, Double>> getPersonId2personId2aCoeff() {
		return this.personId2personId2aCoeff;
	}

	double getACoefficient(final Id<Person> personId1, final Id<Person> personId2) {
		if (this.personId2personId2aCoeff.containsKey(personId1)) {
			return this.personId2personId2aCoeff.get(personId1).getOrDefault(personId2, 0.0);
		} else {
			return 0.0;
		}
	}
}
