package org.matsim.run;

import org.matsim.contrib.common.conventions.vsp.SnzActivities;
import org.matsim.core.config.Config;
import org.matsim.core.config.groups.ScoringConfigGroup;
import org.matsim.core.router.TripStructureUtils;

import java.util.List;

import static org.matsim.contrib.common.conventions.vsp.SubpopulationDefaultNames.*;

/**
 * Defines activity types and optional opening times for person activities and commercial service.
 * Each subpopulation receives only the activity parameters used by its plans; freight and commercial
 * start/end markers are registered separately from the enum values.
 */
public enum Activities {
	home,
	other,
	outside_recreation,
	transport,
	visit,
	edu_kiga(7, 17),
	edu_primary(7, 17),
	edu_secondary(7, 17),
	edu_higher(7, 19),
	edu_other(7, 22),

	work(6, 21),
	work_business(8, 21),
	personal_business(8, 20),
	leisure(9, 27),
	dining(8, 27),
	shop_daily(8, 20),
	shop_other(8, 20),

	// Commercial traffic types
	service;

	/**
	 * Start time of an activity in hours, can be -1 if not defined.
	 */
	private final double start;

	/**
	 * End time of an activity in hours, can be -1 if not defined.
	 */
	private final double end;

	Activities(double start, double end) {
		this.start = start;
		this.end = end;
	}

	Activities() {
		this.start = -1;
		this.end = -1;
	}


	/**
	 * Apply start and end time to params.
	 */
	public ScoringConfigGroup.ActivityParams apply(ScoringConfigGroup.ActivityParams params) {
		if (start >= 0)
			params = params.setOpeningTime(start * 3600.);
		if (end >= 0)
			params = params.setClosingTime(end * 3600.);

		return params;
	}

	/**
	 * Add only the activity params used by each subpopulation.
	 * The scoring set must already exist in the config; this method only manages activity parameters.
	 *
	 * @param splitTypes        also register the duration-binned type variants (type_600 .. type_97200). Only needed
	 *                          for populations whose typical durations are still encoded in the activity type; with
	 *                          the typicalDurations person attribute the untagged types are enough.
	 * @param withOpeningTimes  give the types their opening and closing times. Off for per-activity typical
	 *                          durations, which carry the schedule themselves.
	 * @param subpopulation     the explicitly configured scoring set to extend; mode and utility parameters come from XML.
	 */
	public static void addScoringParams(Config config, boolean splitTypes, boolean withOpeningTimes, String subpopulation) {
		ScoringConfigGroup.ScoringParameterSet target = config.scoring().getAllScoringParameterSetsPerSubpopulation().get(subpopulation);
		if (target == null)
			throw new IllegalArgumentException("Missing scoring parameters for subpopulation '" + subpopulation + "' in the config.");
		addScoringParams(target, splitTypes, withOpeningTimes, subpopulation);
	}

	private static void addScoringParams(ScoringConfigGroup.ScoringParameterSet scoring, boolean splitTypes, boolean withOpeningTimes, String subpopulation) {
		// Long-distance freight plans use their own start/end markers and no service activities.
		if (isLongDistanceFreightSubpopulation(subpopulation)) {
			scoring.addActivityParams(new ScoringConfigGroup.ActivityParams("freight_start").setTypicalDuration(3600));
			scoring.addActivityParams(new ScoringConfigGroup.ActivityParams("freight_end").setTypicalDuration(3600));
			return;
		}
		// Goods and commercial person traffic share service activities and commercial start/end markers.
		if (isCommercialSubpopulation(subpopulation)) {
			addActivityType(scoring, service, splitTypes, withOpeningTimes, false);
			scoring.addActivityParams(new ScoringConfigGroup.ActivityParams("commercial_start").setTypicalDuration(3600));
			scoring.addActivityParams(new ScoringConfigGroup.ActivityParams("commercial_end").setTypicalDuration(3600));
			return;
		}
		// Person plans use the regular activity types, including variants for split overnight activities. Service activities are only used by commercial traffic.
		for (Activities value : Activities.values()) {
			if (value != service) addActivityType(scoring, value, splitTypes, withOpeningTimes, true);
		}
	}

	/**
	 * Registers a base activity type and its requested variants.
	 * Duration suffixes encode typical durations in seconds; morning/evening variants are used for person plans.
	 */
	private static void addActivityType(ScoringConfigGroup.ScoringParameterSet scoring, Activities value,
		boolean splitTypes, boolean withOpeningTimes, boolean splitWrapAround) {
		// Default length if none is given
		ScoringConfigGroup.ActivityParams params = new ScoringConfigGroup.ActivityParams(value.name()).setTypicalDuration(6 * 3600);
		scoring.addActivityParams(withOpeningTimes ? value.apply(params) : params);

//			the _morning and _evening variants that SplitWrapAroundActivities produces to switch off wrap-around
//			scoring; deliberately without opening times, since they are the two halves of an overnight activity.
		if (splitWrapAround) {
			scoring.addActivityParams(new ScoringConfigGroup.ActivityParams(SnzActivities.createMorningActivityType(value.name())).setTypicalDuration(6 * 3600));
			scoring.addActivityParams(new ScoringConfigGroup.ActivityParams(SnzActivities.createEveningActivityType(value.name())).setTypicalDuration(6 * 3600));
		}

		if (splitTypes)
			for (long ii = 600; ii <= 97200; ii += 600) {
				ScoringConfigGroup.ActivityParams binned = new ScoringConfigGroup.ActivityParams(value.name() + "_" + ii).setTypicalDuration(ii);
				scoring.addActivityParams(withOpeningTimes ? value.apply(binned) : binned);
			}
	}

	private static boolean isCommercialSubpopulation(String subpopulation) {
		return SUBPOP_COM_PERSON.equals(subpopulation) || SUBPOP_COM_PERSON_SERVICE.equals(subpopulation) || SUBPOP_GOODS.equals(subpopulation);
	}

	private static boolean isLongDistanceFreightSubpopulation(String subpopulation) {
		return SUBPOP_FREIGHT.equals(subpopulation) || SUBPOP_LONG_DISTANCE_FREIGHT.equals(subpopulation);
	}
}
