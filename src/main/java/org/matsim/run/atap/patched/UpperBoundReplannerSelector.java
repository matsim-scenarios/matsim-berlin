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

import se.vti.atap.matsim.ATAPConfigGroup;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.population.Person;

import it.unimi.dsi.fastutil.ints.Int2DoubleMap;
import it.unimi.dsi.fastutil.ints.Int2DoubleOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import se.vti.utils.misc.fileio.Hacks;

/**
 * Copy of {@code se.vti.atap.matsim.UpperBoundReplannerSelector} from the atap contrib (matsim-libs b7d5336dafe, as released in 2027.0-PR5248), with the
 * selection computed on a sparse representation. <b>General patch</b>: the contrib's decisions (up to the summation
 * order of b) at a fraction of the cost, which grows with persons x replanners there. Used by this package's {@link
 * ATAPReplanning}.
 * <p>
 * The same greedy maximisation of Q. (1) Only the initial replanners (gap > 0) are candidates: a person with gap 0 kept
 * the old plan, so its aSum with everyone is 0 and flipping it changes neither G nor D; Q cannot rise. (2) aSum(p, q) =
 * a[p][q] + a[q][p] is summed once into a neighbour table; b is initialised from it, and a flip updates only the flipped
 * person's neighbours (the contrib sums aSum of every person with every initial replanner, and updates b for every
 * person on every flip). Persons are visited in the contrib's order (the shuffled list of all persons, non-candidates
 * skipped). With a seed S ({@code atapMode.selectorSeed}) the shuffle uses new Random(S + replanning).
 *
 * @author Gunnar Flötteröd (the contrib's class)
 */
class UpperBoundReplannerSelector extends AbstractReplannerSelector {

	// -------------------- CONSTANTS --------------------

	private final double eps = 1e-8;

	private final ATAPConfigGroup greedoConfig;

	private final boolean logReplanningProcess = true;

	private final ATAPConfigGroup.DistanceTransformation distanceTransformation;

	// -------------------- MEMBERS --------------------

	private PopulationDistance populationDistance = null;

	private Double initialGap = null;

	// -------------------- CONSTRUCTION --------------------

	UpperBoundReplannerSelector(final ATAPConfigGroup greedoConfig) {
		super(greedoConfig.newIterationToTargetReplanningRate());
		this.distanceTransformation = greedoConfig.newDistanceTransformation();
		this.greedoConfig = greedoConfig;
	}

	// -------------------- INTERNALS --------------------

	private double effectiveEta(final double currentGap) {
		return this.getTargetReplanningRate();
	}

	private double _Q(final double _G, final double _D2, final double epsilon, final double _D2max) {
		final double transformedD = this.distanceTransformation.transform(Math.sqrt(_D2), Math.sqrt(_D2max));
		return (_G - epsilon) / Math.max(this.eps, transformedD);
	}

	private static Int2DoubleOpenHashMap row(final Int2DoubleOpenHashMap[] rows, final int p) {
		if (rows[p] == null) {
			rows[p] = new Int2DoubleOpenHashMap();
		}
		return rows[p];
	}

	// --------------- OVERRIDING OF AbstractReplannerSelector ---------------

	@Override
	void setDistanceToReplannedPopulation(final PopulationDistance populationDistance) {
		this.populationDistance = populationDistance;
	}

	@Override
	Set<Id<Person>> selectReplannersHook(Map<Id<Person>, Double> personId2gap) {

		// Start with a maximum amount of replanning gap.
		final Set<Id<Person>> replannerIds = personId2gap.entrySet().stream().filter(e -> e.getValue() > 0.0)
				.map(e -> e.getKey()).collect(Collectors.toSet());
		if (replannerIds.size() == 0) {
			return Collections.emptySet();
		}

		// candidates (the initial replanners), indexed in the order of the person list
		final List<Id<Person>> allPersonIds = new ArrayList<>(personId2gap.keySet());
		final Object2IntOpenHashMap<Id<Person>> index = new Object2IntOpenHashMap<>(replannerIds.size());
		index.defaultReturnValue(-1);
		final List<Id<Person>> cands = new ArrayList<>(replannerIds.size());
		for (Id<Person> id : allPersonIds) {
			if (replannerIds.contains(id)) {
				index.put(id, cands.size());
				cands.add(id);
			}
		}
		final int m = cands.size();

		// neighbour table: S(p, q) = a[p][q] + a[q][p] for p != q, and the diagonal a[p][p]
		final Int2DoubleOpenHashMap[] rows = new Int2DoubleOpenHashMap[m];
		final double[] self = new double[m];
		for (Map.Entry<Id<Person>, ConcurrentHashMap<Id<Person>, Double>> e : this.populationDistance
				.getPersonId2personId2aCoeff().entrySet()) {
			final int p = index.getInt(e.getKey());
			if (p < 0) {
				continue;
			}
			for (Map.Entry<Id<Person>, Double> f : e.getValue().entrySet()) {
				final int q = index.getInt(f.getKey());
				if (q < 0) {
					continue;
				}
				final double v = f.getValue();
				if (p == q) {
					self[p] += v;
				} else {
					row(rows, p).addTo(q, v);
					row(rows, q).addTo(p, v);
				}
			}
		}
		final int[][] nb = new int[m][];
		final double[][] nv = new double[m][];
		long nnz = 0;
		for (int p = 0; p < m; p++) {
			if (rows[p] == null) {
				nb[p] = new int[0];
				nv[p] = new double[0];
			} else {
				nb[p] = new int[rows[p].size()];
				nv[p] = new double[rows[p].size()];
				int k = 0;
				for (Int2DoubleMap.Entry f : rows[p].int2DoubleEntrySet()) {
					nb[p][k] = f.getIntKey();
					nv[p][k] = f.getDoubleValue();
					k++;
				}
				nnz += k;
				rows[p] = null;
			}
		}

		// b(p) = sum over replanners r of aSum(p, r), with aSum(p, p) = 2 a[p][p]; at first all candidates replan
		final boolean[] inR = new boolean[m];
		final double[] b = new double[m];
		for (int p = 0; p < m; p++) {
			inR[p] = true;
			double s = 2.0 * self[p];
			for (int k = 0; k < nb[p].length; k++) {
				s += nv[p][k];
			}
			b[p] = s;
		}

		final String logFile = "exact-replanning.log";
		if (this.logReplanningProcess) {
			Hacks.append2file(logFile, "strictly positive gaps: "
					+ ((double) personId2gap.size()) / ((double) personId2gap.size()) + "\n");
			Hacks.append2file(logFile, "G(lambda)\tD(lambda)\tQ(lambda)\n");
		}

		final double _Gall = personId2gap.entrySet().stream().mapToDouble(e -> e.getValue()).sum();
		double _D2allSum = 0.0;
		for (int p = 0; p < m; p++) {
			_D2allSum += b[p];
		}
		final double _D2all = 0.5 * _D2allSum;
		if (this.initialGap == null) {
			this.initialGap = _Gall;
		}

		double _G = replannerIds.stream().mapToDouble(r -> personId2gap.get(r)).sum();
		double _D2 = 0.5 * replannerIds.stream().mapToDouble(r -> b[index.getInt(r)]).sum();
		final double _D2max = _D2;

		final Random rnd = this.seed == null ? null : new Random(this.seed + this.getReplanIteration());

		long flips = 0;
		boolean switched = true;
		while (switched) {
			if (this.logReplanningProcess) {
				Hacks.append2file(logFile, _G + "\t" + Math.sqrt(_D2) + "\t"
						+ this._Q(_G, _D2, this.effectiveEta(_Gall) * _Gall, _D2max) + "\n");
			}

			switched = false;
			if (this.greedoConfig.getShuffleBeforeReplannerSelection()) {
				if (rnd != null) {
					Collections.shuffle(allPersonIds, rnd);
				} else {
					Collections.shuffle(allPersonIds);
				}
			}

			for (Id<Person> candidateId : allPersonIds) {
				final int c = index.getInt(candidateId);
				if (c < 0) {
					continue; // gap 0, plan unchanged: G and D do not depend on this person
				}

				final double candidateGap = personId2gap.get(candidateId);
				final double a = self[c];
				final double bc = b[c];
				final double deltaG;
				final double deltaD2;
				if (inR[c]) {
					deltaG = -candidateGap;
					deltaD2 = -bc + a;
				} else /* candidate is NOT a replanner */ {
					deltaG = +candidateGap;
					deltaD2 = +bc + a;
				}

				// attention, now we maximize
				final double oldQ = this._Q(_G, _D2, this.effectiveEta(_Gall) * _Gall, _D2max);
				final double newQ = this._Q(_G + deltaG, _D2 + deltaD2, this.effectiveEta(_Gall) * _Gall, _D2max);

				if (newQ > oldQ) { // TODO robustify
					_G = Math.max(0.0, _G + deltaG);
					_D2 = Math.max(0.0, _D2 + deltaD2);
					final double deltaSign = inR[c] ? -1.0 : +1.0;
					inR[c] = !inR[c];
					for (int k = 0; k < nb[c].length; k++) {
						b[nb[c][k]] += deltaSign * nv[c][k];
					}
					b[c] += deltaSign * 2.0 * self[c];
					switched = true;
					flips++;

					if (this.greedoConfig.getCheckDistance()) {
						double _Gchecked = 0.0, _D2checked = 0.0;
						for (int p = 0; p < m; p++) {
							if (inR[p]) {
								_Gchecked += personId2gap.get(cands.get(p));
								_D2checked += 0.5 * b[p];
							}
						}
						final boolean gErr = Math.abs(_Gchecked - _G) > 1e-4;
						final boolean d2ErrB = Math.abs(_D2checked - _D2) > 1e-4;
						if (gErr || d2ErrB) {
							String msg = "";
							if (gErr) {
								msg += "\nrecursive _G = " + _G + ", but checked _G = " + _Gchecked;
							}
							if (d2ErrB) {
								msg += "\nrecursive _D2 = " + _D2 + ", but checked _D2(B) = " + _D2checked;
							}
							throw new RuntimeException(msg);
						}
					}
				}
			}
		}

		if (this.logReplanningProcess) {
			Hacks.append2file(logFile, "homogeneity = " + (_Gall / Math.sqrt(_D2all)) / (_G / Math.sqrt(_D2)) + "\n");
			Hacks.append2file(logFile, "\n");
		}
		this.lastCandidates = m;
		this.lastNeighbourEntries = nnz;
		this.lastFlips = flips;

		final Set<Id<Person>> result = new LinkedHashSet<>();
		for (int p = 0; p < m; p++) {
			if (inR[p]) {
				result.add(cands.get(p));
			}
		}
		return result;
	}

	// statistics of the last selection, for ATAPReplanning's log line
	int lastCandidates = 0;
	long lastNeighbourEntries = 0;
	long lastFlips = 0;
}
