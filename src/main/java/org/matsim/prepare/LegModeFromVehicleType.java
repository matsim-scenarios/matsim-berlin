package org.matsim.prepare;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.api.core.v01.population.PlanElement;
import org.matsim.api.core.v01.population.Population;
import org.matsim.application.MATSimAppCommand;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.router.TripStructureUtils;
import org.matsim.vehicles.VehicleType;
import org.matsim.vehicles.VehicleUtils;
import picocli.CommandLine;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

@CommandLine.Command(
	name = "leg-mode-from-vehicle-type",
	description = "Rename vehicle types that persons name for a mode, and give the legs of that mode the new name as their mode."
)
public class LegModeFromVehicleType implements MATSimAppCommand {

	private static final Logger log = LogManager.getLogger(LegModeFromVehicleType.class);

	/**
	 * The person attribute with the vehicle ids per mode, which the simulation writes for the modes of its own run.
	 */
	private static final String VEHICLES = "vehicles";

	/**
	 * The person attribute with the vehicle type per mode.
	 */
	private static final String VEHICLE_TYPES = "vehicleTypes";

	@CommandLine.Parameters(arity = "1", paramLabel = "INPUT", description = "Path to input population")
	private Path input;

	@CommandLine.Option(names = "--output", description = "Path to output population", required = true)
	private Path output;

	@CommandLine.Option(names = "--type", description = "Vehicle types to rename, e.g. light8t=truck8t. The new name is also the mode of " +
		"the legs driven with that type.", split = ",", required = true)
	private Map<String, String> renamedTypes = new HashMap<>();

	public static void main(String[] args) {
		new LegModeFromVehicleType().execute(args);
	}

	@Override
	public Integer call() throws Exception {

		if (!Files.exists(input)) {
			log.error("Input population does not exist: {}", input);
			return 2;
		}

		Population population = PopulationUtils.readPopulation(input.toString());

		Map<String, Integer> persons = new TreeMap<>();
		for (Person person : population.getPersons().values()) {
			for (String mode : rename(person, renamedTypes).values()) {
				persons.merge(mode, 1, Integer::sum);
			}
		}

		persons.forEach((mode, n) -> log.info("{} persons now use mode and vehicle type {}", n, mode));
		if (persons.isEmpty()) {
			log.warn("No person names any of the vehicle types {}", renamedTypes.keySet());
		}

		PopulationUtils.writePopulation(population, output.toString());

		return 0;
	}

	/**
	 * Where the person names one of the given vehicle types for a mode, name the new type for the new mode instead and
	 * move the legs of the old mode onto it. Their routes are dropped, because they belong to the vehicle of the old mode.
	 *
	 * @return the modes that were renamed for this person, old to new
	 */
	static Map<String, String> rename(Person person, Map<String, String> renamedTypes) {

		Map<String, Id<VehicleType>> types = VehicleUtils.getVehicleTypes(person);
		if (types == null) {
			return Map.of();
		}

		Map<String, String> renamedModes = new HashMap<>();
		Map<String, Id<VehicleType>> newTypes = new HashMap<>();
		for (Map.Entry<String, Id<VehicleType>> e : types.entrySet()) {
			String newName = renamedTypes.get(e.getValue().toString());
			if (newName == null) {
				newTypes.put(e.getKey(), e.getValue());
			} else {
				newTypes.put(newName, Id.create(newName, VehicleType.class));
				renamedModes.put(e.getKey(), newName);
			}
		}

		if (renamedModes.isEmpty()) {
			return renamedModes;
		}

		// the attribute is replaced as a whole, inserting would keep the entry of the old mode
		person.getAttributes().removeAttribute(VEHICLE_TYPES);
		VehicleUtils.insertVehicleTypesIntoPersonAttributes(person, newTypes);
		// names a vehicle of the old mode; the simulation writes it again for the modes it runs with
		person.getAttributes().removeAttribute(VEHICLES);

		for (Plan plan : person.getPlans()) {
			for (PlanElement el : plan.getPlanElements()) {
				if (el instanceof Leg leg && renamedModes.containsKey(leg.getMode())) {
					String newMode = renamedModes.get(leg.getMode());
					boolean isRoutingMode = leg.getMode().equals(TripStructureUtils.getRoutingMode(leg));
					// setting the mode clears the routing mode
					leg.setMode(newMode);
					if (isRoutingMode) {
						TripStructureUtils.setRoutingMode(leg, newMode);
					}
					leg.setRoute(null);
				}
			}
		}

		return renamedModes;
	}
}
