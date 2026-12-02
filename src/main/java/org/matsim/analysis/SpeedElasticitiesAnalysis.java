package org.matsim.analysis;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Node;
import org.matsim.application.ApplicationUtils;
import org.matsim.core.config.Config;
import org.matsim.core.network.NetworkUtils;
import org.matsim.vehicles.MatsimVehicleReader;
import org.matsim.vehicles.VehicleUtils;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Shortcut for ElasticitiesAnalysis --speed, including saved speed-parameter reading. */
public final class SpeedElasticitiesAnalysis {

	static final List<String> MODES = List.of("bike", "car", "walk");

	private SpeedElasticitiesAnalysis() { }

	// Retain only the baseline link properties, so reports do not hold every run's full network in memory.
	record LinkSpeed(Id<Node> from, Id<Node> to, double length, double capacity, double lanes, Set<String> modes, double speed) { }

	static Map<Id<Link>, LinkSpeed> readLinks(Path directory) {
		var network = NetworkUtils.readNetwork(ApplicationUtils.matchInput("network.xml", directory).toString());
		Map<Id<Link>, LinkSpeed> links = new LinkedHashMap<>();
		for (var link : network.getLinks().values())
			links.put(link.getId(), new LinkSpeed(link.getFromNode().getId(), link.getToNode().getId(), link.getLength(),
				link.getCapacity(), link.getNumberOfLanes(), Set.copyOf(link.getAllowedModes()), link.getFreespeed()));
		return links;
	}

	public static void main(String[] args) {
		// Both entry points use the same trip counting, validation, CSV writing and dashboard code.
		List<String> options = new ArrayList<>(List.of("--speed"));
		options.addAll(Arrays.asList(args));
		new ElasticitiesAnalysis().execute(options.toArray(String[]::new));
	}

	/** Read the parameters actually saved by the simulation, not factors encoded in folder names. */
	static Map<String, Double> readSpeeds(Path directory, Config config, Map<Id<Link>, LinkSpeed> baselineLinks) {
		if (config.routing().getNetworkModes().contains("walk"))
			throw new IllegalArgumentException("Walking speed experiments require teleported walking.");
		// Use output vehicles: a prepared experiment may have replaced the original input vehicle file.
		var vehicles = VehicleUtils.createVehiclesContainer();
		new MatsimVehicleReader(vehicles).readFile(ApplicationUtils.matchInput("vehicles.xml", directory).toString());
		Map<String, Double> speeds = new LinkedHashMap<>();
		for (String mode : MODES) {
			// Car's vehicle cap may be Infinity. Its experiment changes link free-flow speeds instead.
			if (mode.equals("car")) continue;
			var routing = config.routing().getModeRoutingParams().get(mode);
			// Walking uses routing speed; network-routed bike uses its vehicle cap.
			boolean teleported = mode.equals("walk") || !config.routing().getNetworkModes().contains(mode);
			double speed;
			if (teleported && routing != null && routing.getTeleportedModeSpeed() != null) {
				speed = routing.getTeleportedModeSpeed();
			} else {
				var type = vehicles.getVehicleTypes().get(Id.createVehicleTypeId(mode));
				if (type == null)
					throw new IllegalArgumentException("Missing vehicle type " + mode + " in " + directory);
				speed = type.getMaximumVelocity();
			}
			if (!Double.isFinite(speed) || speed <= 0)
				throw new IllegalArgumentException("Speed must be finite and positive for " + mode + " in " + directory);
			speeds.put(mode, speed);
		}
		speeds.put("car", carSpeed(directory, baselineLinks));
		return Map.copyOf(speeds);
	}

	/** Verify uniform scaling on car links and unchanged speeds elsewhere; return the length-weighted car-link mean. */
	private static double carSpeed(Path directory, Map<Id<Link>, LinkSpeed> baseline) {
		var network = NetworkUtils.readNetwork(ApplicationUtils.matchInput("network.xml", directory).toString());
		if (network.getLinks().size() != baseline.size())
			throw new IllegalArgumentException("Different network links in " + directory);
		Double factor = null;
		double weightedSpeed = 0, length = 0;
		for (var entry : baseline.entrySet()) {
			var before = entry.getValue();
			var link = network.getLinks().get(entry.getKey());
			if (link == null || !before.from.equals(link.getFromNode().getId()) || !before.to.equals(link.getToNode().getId())
				|| before.length != link.getLength() || before.capacity != link.getCapacity()
				|| before.lanes != link.getNumberOfLanes() || !before.modes.equals(link.getAllowedModes()))
				throw new IllegalArgumentException("Link geometry, capacity or modes changed in " + directory + ": " + entry.getKey());
			double after = link.getFreespeed();
			if (!before.modes.contains("car")) {
				if (before.speed != after)
					throw new IllegalArgumentException("Speed changed on a link without car in " + directory + ": " + link.getId());
				continue;
			}
			if (!Double.isFinite(before.speed) || before.speed < 0 || !Double.isFinite(after) || after < 0
				|| before.speed == 0 && after != 0)
				throw new IllegalArgumentException("Invalid car-link free-flow speed in " + directory + ": " + link.getId());
			// Unchanged zero speeds do not identify a multiplier, just as unchanged zero monetary costs do not.
			if (before.speed > 0) {
				double candidate = after / before.speed;
				if (!Double.isFinite(candidate) || factor != null && Math.abs(candidate - factor) > 1e-9 * Math.max(1, Math.abs(factor)))
					throw new IllegalArgumentException("Non-uniform car-link speed factor in " + directory);
				factor = candidate;
			}
			weightedSpeed += after * before.length;
			length += before.length;
		}
		if (factor == null || factor <= 0 || !Double.isFinite(length) || length <= 0 || !Double.isFinite(weightedSpeed) || weightedSpeed <= 0)
			throw new IllegalArgumentException("No positive car-link reference speed in " + directory);
		return weightedSpeed / length;
	}
}
