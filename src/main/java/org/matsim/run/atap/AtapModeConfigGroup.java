package org.matsim.run.atap;

import org.matsim.api.core.v01.TransportMode;
import org.matsim.core.config.ReflectiveConfigGroup;

import java.util.Set;

/**
 * Settings of ATAP mode's patched copies of the contrib ({@link org.matsim.run.atap.patched}) that a run may want to
 * change.
 * <p>
 * Not settings, because the emulation is only right with them: dsim's scoring of days cut by the end of the simulation,
 * no emulated times written into plans, the population distance over dsim's network modes only, vehicle capacity in
 * the pt emulation. Derived from {@code controller.firstIteration}: a run that starts at iteration K &gt; 0 (continued
 * from its iteration-K plans) starts ATAP's replanning counter at K and does not switch every agent in its first
 * replanning.
 */
public final class AtapModeConfigGroup extends ReflectiveConfigGroup {

	public static final String GROUP_NAME = "atapMode";

	@Parameter
	@Comment("Extra rounds of the run's strategies in each replanning, only for the persons whose best plan still emulates "
		+ "below repairBelow (broken days). 0: none, as in the contrib.")
	public int repairRounds = 20;

	@Parameter
	@Comment("Score below which a person's best plan counts as broken for repairRounds.")
	public double repairBelow = 0.0;

	@Parameter
	@Comment("Routing modes whose routes are cached across replannings: their router must return the same result for "
		+ "the same request in every iteration.")
	public Set<String> routeCacheModes = Set.of(TransportMode.pt, TransportMode.walk);

	@Parameter
	@Comment("Routing modes whose routes are cached within one replanning only: their router depends on the run's travel "
		+ "times, but must return the same result for the same request under the same travel times.")
	public Set<String> routeCacheIterationModes = Set.of(TransportMode.bike);

	@Parameter
	@Comment("Write the switch-split records (OUTDIR/switch-split/rep.R.csv.gz) of admitted and held improvers in every "
		+ "replanning. They don't change the run.")
	public boolean switchSplit = true;

	@Parameter
	@Comment("Seed of the replanner selector's shuffle (with the replanning number added). null: unseeded, so runs are "
		+ "not reproducible.")
	public Long selectorSeed = null;

	public AtapModeConfigGroup() {
		super(GROUP_NAME);
	}
}
