package org.matsim.prepare.choices;

import org.matsim.core.controler.Controler;
import org.matsim.run.OpenBerlinScenario;

/**
 * Experiment code, not in the tree (2026-11-20, experiment 2026-11-20-atap-pre3-dsim-1pct). The v7.2-pre-3 run class
 * (michaz/v7.2-pre-3-dsim) with its controler setup minus SimWrapper: only the travel time bindings, so that no dashboards
 * and analyses run at shutdown. Its prepareConfig (strategies, activity scoring, ride from car) and prepareScenario are
 * kept. Scoring is core's from the config (v6.4 parameters); dsim comes from mobsim=dsim (ControlerDefaultsModule).
 */
public class AtapNoDashboards extends OpenBerlinScenario {
	@Override
	protected void prepareControler(Controler controler) {
		controler.addOverridingModule(new OpenBerlinScenario.TravelTimeBinding());
	}
}
