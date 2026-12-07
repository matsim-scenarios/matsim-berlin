package org.matsim.run.atap.patched;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Population;
import org.matsim.api.core.v01.population.PopulationFactory;
import org.matsim.core.config.Config;
import org.matsim.core.scenario.checkers.ScenarioChecker;
import org.matsim.facilities.ActivityFacilities;
import org.matsim.households.Households;
import org.matsim.lanes.Lanes;
import org.matsim.pt.transitSchedule.api.TransitSchedule;
import org.matsim.utils.objectattributes.attributable.Attributes;
import org.matsim.vehicles.Vehicles;

/**
 * The scenario as seen by the scoring of one emulation batch: everything is the run's scenario, except that the
 * population holds only the batch's persons. EventsToScore creates a scoring function for every person of its
 * scenario's population (ScoringFunctionsForPopulation.init) and finishes all of them, so on the full scenario every
 * batch would pay for the whole population and one emulation pass would grow with persons^2 / batchSize.
 * <p>
 * Not in the contrib; used by this package's {@link EmulationEngine}. <b>General patch</b> for the contrib (scales the
 * emulation to large populations; the scores are the same).
 */
final class BatchScenario implements Scenario {

	private final Scenario base;
	private final Population population;

	BatchScenario(final Scenario base, final Collection<? extends Person> persons) {
		this.base = base;
		this.population = new BatchPopulation(base.getPopulation(), persons);
	}

	private static final class BatchPopulation implements Population {

		private final Population base;
		private final Map<Id<Person>, Person> persons;

		BatchPopulation(final Population base, final Collection<? extends Person> persons) {
			this.base = base;
			final Map<Id<Person>, Person> m = new LinkedHashMap<>(persons.size() * 2);
			for (Person p : persons) {
				m.put(p.getId(), p);
			}
			this.persons = Collections.unmodifiableMap(m);
		}

		@Override
		public PopulationFactory getFactory() {
			return this.base.getFactory();
		}

		@Override
		public String getName() {
			return this.base.getName();
		}

		@Override
		public void setName(final String name) {
			throw new UnsupportedOperationException();
		}

		@Override
		public Map<Id<Person>, ? extends Person> getPersons() {
			return this.persons;
		}

		@Override
		public void addPerson(final Person p) {
			throw new UnsupportedOperationException();
		}

		@Override
		public Person removePerson(final Id<Person> personId) {
			throw new UnsupportedOperationException();
		}

		@Override
		public Attributes getAttributes() {
			return this.base.getAttributes();
		}
	}

	@Override
	public Population getPopulation() {
		return this.population;
	}

	@Override
	public Network getNetwork() {
		return this.base.getNetwork();
	}

	@Override
	public TransitSchedule getTransitSchedule() {
		return this.base.getTransitSchedule();
	}

	@Override
	public Config getConfig() {
		return this.base.getConfig();
	}

	@Override
	public void addScenarioElement(final String name, final Object o) {
		throw new UnsupportedOperationException();
	}

	@Override
	public Object getScenarioElement(final String name) {
		return this.base.getScenarioElement(name);
	}

	@Override
	public ActivityFacilities getActivityFacilities() {
		return this.base.getActivityFacilities();
	}

	@Override
	public Vehicles getTransitVehicles() {
		return this.base.getTransitVehicles();
	}

	@Override
	public Vehicles getVehicles() {
		return this.base.getVehicles();
	}

	@Override
	public Households getHouseholds() {
		return this.base.getHouseholds();
	}

	@Override
	public Lanes getLanes() {
		return this.base.getLanes();
	}

	@Override
	public void addScenarioChecker(final ScenarioChecker checker) {
		throw new UnsupportedOperationException();
	}

	@Override
	public void removeScenarioChecker(final ScenarioChecker checker) {
		throw new UnsupportedOperationException();
	}

	@Override
	public List<ScenarioChecker> getScenarioCheckers() {
		return this.base.getScenarioCheckers();
	}

	@Override
	public void checkConsistencyBeforeRun() {
		throw new UnsupportedOperationException();
	}

	@Override
	public void checkConsistencyAfterRun() {
		throw new UnsupportedOperationException();
	}
}
