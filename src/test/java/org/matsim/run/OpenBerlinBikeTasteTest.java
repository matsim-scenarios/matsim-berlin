package org.matsim.run;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.matsim.api.core.v01.Id;
import org.matsim.contrib.common.conventions.vsp.SubpopulationDefaultNames;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.population.PersonUtils;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.core.scoring.functions.IndividualPersonScoringParameters;
import org.matsim.core.scoring.functions.ModeUtilityParameters.Type;

import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class OpenBerlinBikeTasteTest {

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	void replacesExistingDrawsWithBikeCalibration(boolean variationsPreviouslyEnabled) {
		var config = ConfigUtils.createConfig();
		config.global().setRandomSeed(1234);
		var params = config.scoring().getScoringParametersOrDefault(SubpopulationDefaultNames.SUBPOP_PERSON);
		params.getOrCreateModeParams("bike").setConstant(-1.5);
		params.getOrCreateModeParams("car").setConstant(-1.0);
		var taste = params.getOCreateTasteVariationsParams();
		if (variationsPreviouslyEnabled) taste.setVariationsOf(Set.of(Type.constant));
		taste.setIncomeExponent(0.6);
		taste.setExcludeSubpopulations(Set.of(SubpopulationDefaultNames.SUBPOP_LONG_DISTANCE_FREIGHT));

		var scenario = ScenarioUtils.createScenario(config);
		var population = scenario.getPopulation();
		var person = population.getFactory().createPerson(Id.createPersonId("person-0"));
		PopulationUtils.putSubpopulation(person, SubpopulationDefaultNames.SUBPOP_PERSON);
		PersonUtils.setIncome(person, 2000);
		PersonUtils.setModeTasteVariations(person, Map.of("bike", Map.of(Type.constant, 0.3), "car", Map.of(Type.constant, 2.0)));
		population.addPerson(person);
		var truck = population.getFactory().createPerson(Id.createPersonId("truck"));
		PopulationUtils.putSubpopulation(truck, SubpopulationDefaultNames.SUBPOP_LONG_DISTANCE_FREIGHT);
		population.addPerson(truck);

		new OpenBerlinScenario().prepareScenario(scenario);

		// Reference draw from calibration build f0ea79d with --bike-taste-range=-5,5.
		double offset = -0.8927389956507215;
		assertThat(PersonUtils.getModeTasteVariations(person)).isEqualTo(Map.of("bike", Map.of(Type.constant, offset)));
		var scoring = new IndividualPersonScoringParameters(scenario);
		var scored = scoring.getScoringParameters(person);
		assertThat(scored.modeParams.get("bike").constant).isEqualTo(-1.5 + offset);
		assertThat(scored.modeParams.get("car").constant).isEqualTo(-1.0);
		assertThat(taste.getIncomeExponent()).isEqualTo(0.6);
		assertThat(PersonUtils.getModeTasteVariations(truck)).isNull();
		assertThat(scoring.getScoringParameters(truck).modeParams.get("bike").constant).isEqualTo(-1.5);
	}
}
