package org.matsim.run.scoring;

import com.google.inject.Provides;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.population.Person;
import org.matsim.application.analysis.population.VttsParameters;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.events.ActivityStartEvent;
import org.matsim.api.core.v01.events.Event;
import org.matsim.api.core.v01.population.PassengerRoute;
import org.matsim.core.config.Config;
import org.matsim.core.config.groups.ScoringConfigGroup;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.router.TripStructureUtils;
import org.matsim.core.scoring.ScoringFunctionFactory;
import org.matsim.core.scoring.SumScoringFunction;
import org.matsim.core.scoring.functions.CharyparNagelScoringFunctionFactory;
import org.matsim.core.scoring.functions.ScoringParameters;
import org.matsim.core.scoring.functions.ScoringParametersForPerson;
import org.matsim.core.utils.geometry.CoordUtils;

/**
 * Adds Berlin's distance-dependent value of travel time savings (VTTS) to standard plan scoring.
 * The BVWP lookup supplies a passenger VTTS for the whole trip's beeline distance. The correction
 * uses that value to replace each leg's travel-time coefficient in the score.
 * <p>
 * The scorer and the dashboard use the same coefficient calculation, including the driver time
 * term for ride. Berlin enables this module with {@code --bvwp-vtts}.
 */
@SuppressWarnings("removal") // QSim in the pinned MATSim version needs the scoring event hook for destination coordinates.
public final class DistanceDependentVttsScoring implements SumScoringFunction.TripScoring, SumScoringFunction.ArbitraryEventScoring {

	private final ScoringParameters parameters;
	private final double referenceBetaMoney;
	private final double rideDriverTimeUtility;
	private Coord arrivalCoord;
	private double score;

	private DistanceDependentVttsScoring(ScoringParameters parameters, double referenceBetaMoney, double rideDriverTimeUtility) {
		this.parameters = parameters;
		this.referenceBetaMoney = referenceBetaMoney;
		this.rideDriverTimeUtility = rideDriverTimeUtility;
	}

	/** Convert the shortest Table 19 band from euros per hour to performing utility per hour. */
	public static void configurePerforming(ScoringConfigGroup scoring) {
		double referenceBetaMoney = scoring.getDefaultMarginalUtilityOfMoney();
		scoring.setDefaultPerforming_utils_hr(BvwpVtts.SHORTEST_BAND_EUROS_PER_HOUR * referenceBetaMoney);
	}

	/**
	 * Installs the scoring correction and the dashboard parameters.
	 *
	 * @param rideDriverAlpha additional driver hours per passenger ride hour, as in Berlin's base ride scoring
	 */
	public static AbstractModule module(double rideDriverAlpha) {
		return new AbstractModule() {
			@Override
			public void install() {
				bind(CharyparNagelScoringFunctionFactory.class);
			}

			@Provides
			ScoringFunctionFactory scoringFactory(CharyparNagelScoringFunctionFactory delegate,
					ScoringParametersForPerson parameters, Config config) {
				double referenceBetaMoney = config.scoring().getDefaultMarginalUtilityOfMoney();
				double driverTimeUtility = rideDriverTimeUtility(config, rideDriverAlpha);
				return person -> {
					// Add a scoring component that accumulates the travel-time adjustment for each leg.
					var sum = (SumScoringFunction) delegate.createNewScoringFunction(person);
					sum.addScoringFunction(new DistanceDependentVttsScoring(parameters.getScoringParameters(person), referenceBetaMoney,
						driverTimeUtility));
					return sum;
				};
			}

			@Provides
			VttsParameters analysisParameters(ScoringParametersForPerson parameters, Config config) {
				double referenceBetaMoney = config.scoring().getDefaultMarginalUtilityOfMoney();
				double driverTimeUtility = rideDriverTimeUtility(config, rideDriverAlpha);
				return new VttsParameters() {
					public double marginalUtilityOfMoney(Person person) {
						// The dashboard converts utility to euros using this person's money coefficient.
						return parameters.getScoringParameters(person).marginalUtilityOfMoney;
					}

					@Override
					public double marginalUtilityOfTraveling(Person person, String mode, TripStructureUtils.Trip trip) {
						double passengerTimeUtility = coefficient(parameters.getScoringParameters(person), referenceBetaMoney,
							trip.getOriginActivity().getCoord(), trip.getDestinationActivity().getCoord());
						return withRideDriverTime(passengerTimeUtility, mode, driverTimeUtility);
					}
				};
			}
		};
	}

	@Override
	public void handleEvent(Event event) {
		// Record the actual destination of the trip. Transfers and access stages are part of the trip.
		if (event instanceof ActivityStartEvent start && !TripStructureUtils.isStageActivityType(start.getActType())) {
			arrivalCoord = start.getCoord();
		}
	}

	@Override
	public void handleTrip(TripStructureUtils.Trip trip) {
		Coord origin = trip.getOriginActivity().getCoord();
		Coord destination = trip.getDestinationActivity().getCoord();
		if (destination == null) {
			// QSim can supply a destination activity with only a link ID.
			destination = arrivalCoord;
		}
		arrivalCoord = null;
		if (origin == null || destination == null) {
			throw new IllegalStateException("VTTS requires both main activity coordinates for " + trip);
		}

		// Resolve distance once between the two main activities, then apply the coefficient to each leg's time.
		double passengerTimeUtility = coefficient(parameters, referenceBetaMoney, origin, destination);
		for (var leg : trip.getLegsOnly()) {
			String legMode = leg.getMode();
			var mode = parameters.modeParams.get(legMode);
			// Mirror CharyparNagelLegScoring when an access or transfer walk has no explicit parameters.
			if (mode == null && (TransportMode.transit_walk.equals(legMode) || TransportMode.non_network_walk.equals(legMode))) {
				mode = parameters.modeParams.get(TransportMode.walk);
			}
			double baseBetaTravel = mode.marginalUtilityOfTraveling_s * 3600;
			double targetBetaTravel = withRideDriverTime(passengerTimeUtility, legMode, rideDriverTimeUtility);
			double seconds = leg.getTravelTime().seconds();
			if (leg.getRoute() instanceof PassengerRoute passenger) {
				// CharyparNagelLegScoring already replaces travel utility with waiting utility before boarding.
				seconds -= passenger.getBoardingTime().seconds() - leg.getDepartureTime().seconds();
			}
			// scoreCorrection = (targetBetaTravel - baseBetaTravel) * experiencedLegHours
			// targetBetaTravel includes the driver term for ride. Experienced leg hours are seconds / 3600.
			score += (targetBetaTravel - baseBetaTravel) * (seconds / 3600);
		}
	}

	@Override
	public double getScore() {
		return score;
	}

	private static double rideDriverTimeUtility(Config config, double alpha) {
		var scoring = config.scoring();
		double carTimeUtility = scoring.getOrCreateDefaultModeParams(TransportMode.car).getMarginalUtilityOfTraveling();
		// Match the driver term in RideScoringParamsFromCarParams using the same config and alpha.
		return alpha * (carTimeUtility - scoring.getDefaultPerforming_utils_hr());
	}

	private static double withRideDriverTime(double passengerTimeUtility, String mode, double driverTimeUtility) {
		// The BVWP lookup values the passenger's time. A ride leg also carries Berlin's driver penalty.
		return TransportMode.ride.equals(mode) ? passengerTimeUtility + driverTimeUtility : passengerTimeUtility;
	}

	/**
	 * Calculates the passenger's travel-time coefficient in utils per hour using Equation (3).
	 * Time saved frees an hour for performing the activity and removes an hour of travel utility.
	 * Subtract the BVWP value, converted to utility with the configured income-independent money
	 * coefficient, from the person's performing coefficient.
	 */
	private static double coefficient(ScoringParameters parameters, double referenceMoney, Coord origin, Coord destination) {
		if (origin == null || destination == null) return Double.NaN;
		double metres = CoordUtils.calcEuclideanDistance(origin, destination);
		// Equation (3): targetBetaTravel = betaPerforming - VTTS(beelineDistance) * referenceBetaMoney
		// betaPerforming = parameters.marginalUtilityOfPerforming_s * 3600 (utils/hour)
		// BVWP lookup: BvwpVtts.eurosPerHour(metres) maps the beeline distance to Table 19 VTTS (EUR/hour).
		// referenceBetaMoney = referenceMoney (configured income-independent utils/EUR)
		// In the Berlin BVWP run, 4.27 utils/hour of performing and 1 util/EUR give
		// zero passenger travel utility per hour through 10 km: 4.27 - 4.27 * 1 = 0.
		return parameters.marginalUtilityOfPerforming_s * 3600 - BvwpVtts.eurosPerHour(metres) * referenceMoney;
	}

	@Override
	public void finish() {
	}

	@Override
	public void explainScore(StringBuilder out) {
		out.append("vtts_correction_util=").append(score);
	}
}
