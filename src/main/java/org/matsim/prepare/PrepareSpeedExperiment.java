package org.matsim.prepare;

import org.matsim.api.core.v01.Id;
import org.matsim.application.MATSimAppCommand;
import org.matsim.core.config.ConfigGroup;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.network.NetworkUtils;
import org.matsim.run.HttpAuthentication;
import org.matsim.vehicles.MatsimVehicleReader;
import org.matsim.vehicles.MatsimVehicleWriter;
import org.matsim.vehicles.VehicleUtils;
import picocli.CommandLine;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Prepare one speed experiment for the normal Berlin runner, without loading or changing plans.
 * Car scales free-flow speeds on links allowing car; bike changes its vehicle cap, and walk its routing speed.
 * run.args contains the options the jobscript appends when starting the simulation.
 */
@CommandLine.Command(name = "prepare-speed-experiment", mixinStandardHelpOptions = true)
public final class PrepareSpeedExperiment implements MATSimAppCommand {

	@CommandLine.Option(names = "--config", required = true)
	private Path configPath;

	@CommandLine.Option(names = "--output", required = true, description = "Preparation directory, separate from the simulation output.")
	private Path output;

	@CommandLine.Option(names = "--mode", defaultValue = "base", description = "base, bike, car or walk")
	private String mode;

	@CommandLine.Option(names = "--factor", defaultValue = "1.0")
	private double factor;

	public static void main(String[] args) {
		new PrepareSpeedExperiment().execute(args);
	}

	@Override
	public Integer call() throws Exception {
		if (!List.of("base", "bike", "car", "walk").contains(mode))
			throw new IllegalArgumentException("Mode must be base, bike, car or walk.");
		if (!Double.isFinite(factor) || factor <= 0 || mode.equals("base") && factor != 1)
			throw new IllegalArgumentException("Speed factors must be finite and positive; base must use 1.");
		HttpAuthentication.installFromEnvironment();
		var config = ConfigUtils.loadConfig(configPath.toString());
		if (mode.equals("walk") && config.routing().getNetworkModes().contains("walk"))
			throw new IllegalArgumentException("Walking speed experiments require teleported walking.");
		Files.createDirectories(output);
		List<String> args = new ArrayList<>();
		// The continued base produces an empty argument file and keeps the original scenario settings.
		if (mode.equals("car") && factor != 1) {
			if (config.network().isTimeVariantNetwork())
				throw new IllegalArgumentException("Car speed experiments require a static network.");
			var network = NetworkUtils.readNetwork(config.network().getInputFileURL(config.getContext()).toString());
			int changed = 0;
			for (var link : network.getLinks().values()) {
				if (!link.getAllowedModes().contains("car")) continue;
				// The speed belongs to the link: other modes using this same link may also be affected.
				double speed = link.getFreespeed() * factor;
				if (!Double.isFinite(speed) || speed < 0)
					throw new IllegalArgumentException("Invalid free-flow speed on car link " + link.getId());
				link.setFreespeed(speed);
				changed++;
			}
			if (changed == 0) throw new IllegalArgumentException("No links allow car in the input network.");
			Path prepared = output.resolve("network.xml.gz").toAbsolutePath();
			NetworkUtils.writeNetwork(network, prepared.toString());
			args.add("--config:network.inputNetworkFile");
			args.add(prepared.toString());
		} else if (!mode.equals("base") && factor != 1) {
			var routing = config.routing().getModeRoutingParams().get(mode);
			boolean teleported = mode.equals("walk") || !config.routing().getNetworkModes().contains(mode);
			if (teleported && routing != null && routing.getTeleportedModeSpeed() != null) {
				// Teleported travel time is distance / routing speed; no vehicle file needs changing.
				double speed = checkedSpeed(routing.getTeleportedModeSpeed());
				args.add("--config:routing.teleportedModeParameters[mode=" + mode + "].teleportedModeSpeed");
				args.add(Double.toString(checkedSpeed(speed * factor)));
			} else {
				if (mode.equals("walk")) throw new IllegalArgumentException("Walk needs a teleportedModeSpeed.");
				var vehicles = VehicleUtils.createVehiclesContainer();
				String file = config.vehicles().getVehiclesFile();
				if (file == null) throw new IllegalArgumentException("Config needs a vehiclesFile for " + mode);
				// Resolve relative paths and remote URLs against the original config's location.
				new MatsimVehicleReader(vehicles).readURL(ConfigGroup.getInputFileURL(config.getContext(), file));
				var type = vehicles.getVehicleTypes().get(Id.createVehicleTypeId(mode));
				if (type == null) throw new IllegalArgumentException("Missing vehicle type " + mode);
				// Change only the selected vehicle type's cap. Road speeds and congestion still constrain travel.
				type.setMaximumVelocity(checkedSpeed(checkedSpeed(type.getMaximumVelocity()) * factor));
				Path prepared = output.resolve("vehicles.xml.gz").toAbsolutePath();
				new MatsimVehicleWriter(vehicles).writeFile(prepared.toString());
				// The MATSim writer can swallow I/O errors; verify the saved parameter before using it.
				var saved = VehicleUtils.createVehiclesContainer();
				new MatsimVehicleReader(saved).readFile(prepared.toString());
				var savedType = saved.getVehicleTypes().get(type.getId());
				if (savedType == null || savedType.getMaximumVelocity() != type.getMaximumVelocity())
					throw new IOException("Could not save speed change to " + prepared);
				args.add("--config:vehicles.vehiclesFile");
				args.add(prepared.toString());
			}
		}
		// One argument per line lets Bash read paths containing spaces without evaluating shell code.
		Files.write(output.resolve("run.args"), args);
		return 0;
	}

	private static double checkedSpeed(double speed) {
		if (!Double.isFinite(speed) || speed <= 0)
			throw new IllegalArgumentException("Speed must be finite and positive: " + speed);
		return speed;
	}
}
