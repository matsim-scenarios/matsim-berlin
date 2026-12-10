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
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.router.TripStructureUtils;
import org.matsim.core.scoring.ScoringFunctionFactory;
import org.matsim.core.scoring.SumScoringFunction;
import org.matsim.core.scoring.functions.CharyparNagelScoringFunctionFactory;
import org.matsim.core.scoring.functions.ScoringParameters;
import org.matsim.core.scoring.functions.ScoringParametersForPerson;
import org.matsim.core.utils.geometry.CoordUtils;

/** Berlin's Equation (3) correction, shared with the single-run VTTS analysis. */
@SuppressWarnings("removal") // PR5248's QSim passes the destination coordinate through the scoring event hook.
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
		if (event instanceof ActivityStartEvent start && !TripStructureUtils.isStageActivityType(start.getActType())) {
			arrivalCoord = start.getCoord();
		}
	}

	@Override
	public void handleTrip(TripStructureUtils.Trip trip) {
		Coord origin = trip.getOriginActivity().getCoord();
		Coord destination = trip.getDestinationActivity().getCoord();
		if (destination == null) {
			destination = arrivalCoord;
		}
		arrivalCoord = null;
		if (origin == null || destination == null) {
			throw new IllegalStateException("VTTS requires both main activity coordinates for " + trip);
		}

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
		return TransportMode.ride.equals(mode) ? passengerTimeUtility + driverTimeUtility : passengerTimeUtility;
	}

	private static double coefficient(ScoringParameters parameters, double referenceMoney, Coord origin, Coord destination) {
		if (origin == null || destination == null) return Double.NaN;
		double metres = CoordUtils.calcEuclideanDistance(origin, destination);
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
