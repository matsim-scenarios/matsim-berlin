package org.matsim.run;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.groups.ControllerConfigGroup;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.core.population.routes.RouteUtils;
import org.matsim.core.router.util.TravelTime;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.dsim.DSimConfigGroup;
import org.matsim.vehicles.Vehicle;
import org.matsim.vehicles.VehicleType;
import org.matsim.vehicles.VehicleUtils;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class TeleportedNetworkModeTravelTimeUpdaterTest {

	/**
	 * Link travel time of 50 s before 1000 s, 200 s afterwards.
	 */
	private static final TravelTime TIME_DEPENDENT = (link, time, person, vehicle) -> time < 1000 ? 50 : 200;

	private Scenario scenario;
	private Person person;

	@BeforeEach
	void setUp() {
		scenario = ScenarioUtils.createScenario(ConfigUtils.createConfig());
		Network network = scenario.getNetwork();

		// chain of three links with 100 m length and 10 m/s free speed
		Node n0 = NetworkUtils.createAndAddNode(network, Id.createNodeId("0"), new Coord(0, 0));
		Node n1 = NetworkUtils.createAndAddNode(network, Id.createNodeId("1"), new Coord(100, 0));
		Node n2 = NetworkUtils.createAndAddNode(network, Id.createNodeId("2"), new Coord(200, 0));
		Node n3 = NetworkUtils.createAndAddNode(network, Id.createNodeId("3"), new Coord(300, 0));
		NetworkUtils.createAndAddLink(network, Id.createLinkId("01"), n0, n1, 100, 10, 1000, 1);
		NetworkUtils.createAndAddLink(network, Id.createLinkId("12"), n1, n2, 100, 10, 1000, 1);
		NetworkUtils.createAndAddLink(network, Id.createLinkId("23"), n2, n3, 100, 10, 1000, 1);

		person = scenario.getPopulation().getFactory().createPerson(Id.createPersonId("p"));

		// ride vehicle with 5 m/s max velocity, i.e. slower than the free speed of the arrival link
		VehicleType rideType = VehicleUtils.createVehicleType(Id.create(TransportMode.ride, VehicleType.class));
		rideType.setMaximumVelocity(5);
		scenario.getVehicles().addVehicleType(rideType);
		Id<Vehicle> rideVehicle = Id.createVehicleId("p_ride");
		scenario.getVehicles().addVehicle(VehicleUtils.createVehicle(rideVehicle, rideType));
		VehicleUtils.insertVehicleIdsIntoAttributes(person, Map.of(TransportMode.ride, rideVehicle));
	}

	private Leg createLeg(Plan plan, String mode, double departureTime, String startLink, String endLink) {
		Leg leg = PopulationUtils.createAndAddLeg(plan, mode);
		NetworkRoute route = RouteUtils.createLinkNetworkRouteImpl(Id.createLinkId(startLink),
			startLink.equals(endLink) ? List.of() : List.of(Id.createLinkId("12")), Id.createLinkId(endLink));
		route.setTravelTime(999);
		leg.setRoute(route);
		leg.setTravelTime(999);
		leg.setDepartureTime(departureTime);
		return leg;
	}

	private int update(Plan plan) {
		return TeleportedNetworkModeTravelTimeUpdater.updatePlan(plan, Map.of(TransportMode.ride, TIME_DEPENDENT),
			scenario.getNetwork(), scenario.getVehicles());
	}

	@Test
	void travelTimeFollowsRouteAndDepartureTime() {
		Plan plan = PopulationUtils.createPlan(person);
		Leg early = createLeg(plan, TransportMode.ride, 0, "01", "23");
		Leg late = createLeg(plan, TransportMode.ride, 1000, "01", "23");
		List<Id<Link>> linksBefore = ((NetworkRoute) early.getRoute()).getLinkIds();

		assertThat(update(plan)).isZero();

		// path: link 12 only (departure link not counted); arrival link: 100 m / min(5, 10) m/s = 20 s
		assertThat(early.getTravelTime().seconds()).isEqualTo(50);
		assertThat(early.getRoute().getTravelTime().seconds()).isEqualTo(70);
		assertThat(late.getTravelTime().seconds()).isEqualTo(200);
		assertThat(late.getRoute().getTravelTime().seconds()).isEqualTo(220);

		// no re-route
		assertThat(((NetworkRoute) early.getRoute()).getLinkIds()).isEqualTo(linksBefore);
	}

	@Test
	void otherModesAreUntouched() {
		Plan plan = PopulationUtils.createPlan(person);
		Leg car = createLeg(plan, TransportMode.car, 0, "01", "23");

		update(plan);

		assertThat(car.getTravelTime().seconds()).isEqualTo(999);
		assertThat(car.getRoute().getTravelTime().seconds()).isEqualTo(999);
	}

	@Test
	void sameStartAndEndLinkTakesNoTime() {
		Plan plan = PopulationUtils.createPlan(person);
		Leg leg = createLeg(plan, TransportMode.ride, 0, "12", "12");

		update(plan);

		assertThat(leg.getTravelTime().seconds()).isZero();
		assertThat(leg.getRoute().getTravelTime().seconds()).isZero();
	}

	@Test
	void legWithoutDepartureTimeIsSkipped() {
		Plan plan = PopulationUtils.createPlan(person);
		Leg leg = createLeg(plan, TransportMode.ride, 0, "01", "23");
		leg.setDepartureTimeUndefined();

		assertThat(update(plan)).isEqualTo(1);
		assertThat(leg.getRoute().getTravelTime().seconds()).isEqualTo(999);
	}

	@Test
	void teleportedModesDependOnMobsim() {
		Config config = ConfigUtils.createConfig();
		config.routing().setNetworkModes(Set.of("car", "truck", "freight", "ride", "bike"));
		config.qsim().setMainModes(Set.of("car", "truck", "freight", "bike"));
		ConfigUtils.addOrGetModule(config, DSimConfigGroup.class).setNetworkModes(Set.of("car", "truck", "freight"));

		config.controller().setMobsim(ControllerConfigGroup.MobsimType.qsim.name());
		assertThat(TeleportedNetworkModeTravelTimeUpdater.getTeleportedNetworkModes(config)).containsExactlyInAnyOrder("ride");

		config.controller().setMobsim(ControllerConfigGroup.MobsimType.dsim.name());
		assertThat(TeleportedNetworkModeTravelTimeUpdater.getTeleportedNetworkModes(config)).containsExactlyInAnyOrder("ride", "bike");
	}
}
