package org.matsim.prepare;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.router.TripStructureUtils;
import org.matsim.vehicles.Vehicle;
import org.matsim.vehicles.VehicleType;
import org.matsim.vehicles.VehicleUtils;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class LegModeFromVehicleTypeTest {

	private static final Map<String, String> TYPES = Map.of("light8t", "truck8t", "medium18t", "truck18t", "heavy40t", "truck40t");

	@Test
	void legsFollowTheRenamedVehicleType() {
		Person person = person("truck", "medium18t");

		assertThat(LegModeFromVehicleType.rename(person, TYPES)).containsExactly(Map.entry("truck", "truck18t"));

		assertThat(VehicleUtils.getVehicleTypes(person)).containsExactly(Map.entry("truck18t", Id.create("truck18t", VehicleType.class)));
		assertThat(person.getAttributes().getAttribute("vehicles")).isNull();
		List<Leg> legs = TripStructureUtils.getLegs(person.getSelectedPlan());
		assertThat(legs).hasSize(2);
		assertThat(legs).allSatisfy(leg -> assertThat(leg.getMode()).isEqualTo("truck18t"));
		assertThat(TripStructureUtils.getRoutingMode(legs.get(0))).isEqualTo("truck18t");
		assertThat(TripStructureUtils.getRoutingMode(legs.get(1))).isNull();
	}

	@Test
	void otherVehicleTypesAreLeftAlone() {
		Person person = person(TransportMode.car, "vwCaddy");

		assertThat(LegModeFromVehicleType.rename(person, TYPES)).isEmpty();

		assertThat(VehicleUtils.getVehicleTypes(person)).containsExactly(Map.entry(TransportMode.car, Id.create("vwCaddy", VehicleType.class)));
		assertThat(person.getAttributes().getAttribute("vehicles")).isNotNull();
		assertThat(TripStructureUtils.getLegs(person.getSelectedPlan())).allSatisfy(leg -> assertThat(leg.getMode()).isEqualTo(TransportMode.car));
	}

	@Test
	void personsWithoutAVehicleTypeAreLeftAlone() {
		Person person = PopulationUtils.getFactory().createPerson(Id.createPersonId("freight"));
		Plan plan = PopulationUtils.createPlan(person);
		PopulationUtils.createAndAddActivity(plan, "freight_start");
		PopulationUtils.createAndAddLeg(plan, "truck");
		PopulationUtils.createAndAddActivity(plan, "freight_end");
		person.addPlan(plan);

		assertThat(LegModeFromVehicleType.rename(person, TYPES)).isEmpty();

		assertThat(TripStructureUtils.getLegs(plan)).allSatisfy(leg -> assertThat(leg.getMode()).isEqualTo("truck"));
	}

	/**
	 * A commercial tour with two legs of the given mode, the first of them with a routing mode.
	 */
	private static Person person(String mode, String vehicleType) {
		Person person = PopulationUtils.getFactory().createPerson(Id.createPersonId("tour"));
		VehicleUtils.insertVehicleTypesIntoPersonAttributes(person, Map.of(mode, Id.create(vehicleType, VehicleType.class)));
		VehicleUtils.insertVehicleIdsIntoPersonAttributes(person, Map.of(mode, Id.create("tour_" + mode, Vehicle.class)));

		Plan plan = PopulationUtils.createPlan(person);
		PopulationUtils.createAndAddActivity(plan, "commercial_start");
		TripStructureUtils.setRoutingMode(PopulationUtils.createAndAddLeg(plan, mode), mode);
		PopulationUtils.createAndAddActivity(plan, "service");
		PopulationUtils.createAndAddLeg(plan, mode);
		PopulationUtils.createAndAddActivity(plan, "commercial_end");
		person.addPlan(plan);
		person.setSelectedPlan(plan);
		return person;
	}
}
