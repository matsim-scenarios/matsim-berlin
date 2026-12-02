package org.matsim.analysis;

import org.matsim.api.core.v01.Id;
import org.matsim.application.ApplicationUtils;
import org.matsim.core.config.Config;
import org.matsim.vehicles.MatsimVehicleReader;
import org.matsim.vehicles.VehicleUtils;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Shortcut for ElasticitiesAnalysis --speed, including saved speed-parameter reading. */
public final class SpeedElasticitiesAnalysis {

	static final List<String> MODES = List.of("bike", "car", "walk");

	private SpeedElasticitiesAnalysis() { }

	public static void main(String[] args) {
		// Both entry points use the same trip counting, validation, CSV writing and dashboard code.
		List<String> options = new ArrayList<>(List.of("--speed"));
		options.addAll(Arrays.asList(args));
		new ElasticitiesAnalysis().execute(options.toArray(String[]::new));
	}

	/** Read the parameters actually saved by the simulation, not factors encoded in folder names. */
	static Map<String, Double> readSpeeds(Path directory, Config config) {
		if (config.routing().getNetworkModes().contains("walk"))
			throw new IllegalArgumentException("Walking speed experiments require teleported walking.");
		// Use output vehicles: a prepared experiment may have replaced the original input vehicle file.
		var vehicles = VehicleUtils.createVehiclesContainer();
		new MatsimVehicleReader(vehicles).readFile(ApplicationUtils.matchInput("vehicles.xml", directory).toString());
		Map<String, Double> speeds = new LinkedHashMap<>();
		for (String mode : MODES) {
			var routing = config.routing().getModeRoutingParams().get(mode);
			// Walking uses the routing speed. Network-routed bike/car use vehicle caps, not achieved trip speeds.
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
		return Map.copyOf(speeds);
	}
}
