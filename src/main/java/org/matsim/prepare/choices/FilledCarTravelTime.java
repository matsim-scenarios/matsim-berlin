package org.matsim.prepare.choices;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.events.LinkEnterEvent;
import org.matsim.api.core.v01.events.VehicleEntersTrafficEvent;
import org.matsim.api.core.v01.events.handler.LinkEnterEventHandler;
import org.matsim.api.core.v01.events.handler.VehicleEntersTrafficEventHandler;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.population.Person;
import org.matsim.core.router.util.TravelTime;
import org.matsim.vehicles.Vehicle;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Experiment code, not in the tree (2026-11-19, experiment 2026-11-17-atap-smoke-v8pre-1pct). Car link travel times as
 * the TravelTimeCalculator has them, except that a 15-min bin no car entered (which the calculator reports at free
 * speed, travelTimeAggregator optimistic) takes the mean of the observed bins on the same link within +-window bins;
 * free speed if there are none. Counter: car-mode vehicles entering a link, by entry bin, in the mobsim.
 */
public final class FilledCarTravelTime implements TravelTime {

	public static final class Counter implements VehicleEntersTrafficEventHandler, LinkEnterEventHandler {
		final int binSize, binCnt;
		final Set<Id<Vehicle>> car = new HashSet<>();
		final Map<Id<Link>, int[]> counts = new HashMap<>();

		public Counter(int binSize, int binCnt) {
			this.binSize = binSize;
			this.binCnt = binCnt;
		}

		@Override
		public void reset(int iteration) {
			car.clear();
			counts.clear();
		}

		@Override
		public void handleEvent(VehicleEntersTrafficEvent e) {
			if ("car".equals(e.getNetworkMode()))
				car.add(e.getVehicleId());
		}

		@Override
		public void handleEvent(LinkEnterEvent e) {
			if (car.contains(e.getVehicleId()))
				counts.computeIfAbsent(e.getLinkId(), k -> new int[binCnt])[Math.min(binCnt - 1, (int) (e.getTime() / binSize))]++;
		}
	}

	private final TravelTime base;
	private final int binSize, binCnt;
	private final Map<Id<Link>, double[]> values = new HashMap<>();
	public final long filled, observed;

	public FilledCarTravelTime(TravelTime base, Counter counter, int window, Network network) {
		this.base = base;
		this.binSize = counter.binSize;
		this.binCnt = counter.binCnt;
		long f = 0, o = 0;
		for (Map.Entry<Id<Link>, int[]> e : counter.counts.entrySet()) {
			Link link = network.getLinks().get(e.getKey());
			if (link == null)
				continue;
			int[] c = e.getValue();
			double[] obs = new double[binCnt];
			for (int b = 0; b < binCnt; b++)
				obs[b] = base.getLinkTravelTime(link, (b + 0.5) * binSize, null, null);
			double[] v = new double[binCnt];
			for (int b = 0; b < binCnt; b++) {
				if (c[b] > 0) {
					v[b] = obs[b];
					o++;
					continue;
				}
				double sum = 0;
				int n = 0;
				for (int d = -window; d <= window; d++) {
					int bb = b + d;
					if (d != 0 && bb >= 0 && bb < binCnt && c[bb] > 0) {
						sum += obs[bb];
						n++;
					}
				}
				v[b] = n > 0 ? sum / n : obs[b];
				if (n > 0)
					f++;
			}
			values.put(e.getKey(), v);
		}
		this.filled = f;
		this.observed = o;
	}

	@Override
	public double getLinkTravelTime(Link link, double time, Person person, Vehicle vehicle) {
		double[] v = values.get(link.getId());
		if (v == null)
			return base.getLinkTravelTime(link, time, person, vehicle);
		return v[Math.min(binCnt - 1, (int) (time / binSize))];
	}
}
