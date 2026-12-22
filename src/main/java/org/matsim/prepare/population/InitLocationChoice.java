package org.matsim.prepare.population;

import it.unimi.dsi.fastutil.doubles.DoubleList;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import me.tongfei.progressbar.ProgressBar;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.geotools.api.feature.simple.SimpleFeature;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.index.strtree.STRtree;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.population.Activity;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.api.core.v01.population.Population;
import org.matsim.application.MATSimAppCommand;
import org.matsim.application.options.ShpOptions;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.network.algorithms.TransportModeNetworkFilter;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.population.algorithms.ParallelPersonAlgorithmUtils;
import org.matsim.core.population.algorithms.PersonAlgorithm;
import org.matsim.core.router.TripStructureUtils;
import org.matsim.core.utils.geometry.CoordUtils;
import org.matsim.core.utils.geometry.geotools.MGC;
import org.matsim.facilities.ActivityFacility;
import org.matsim.prepare.RunOpenBerlinCalibration;
import org.matsim.prepare.facilities.AttributedActivityFacility;
import org.matsim.run.OpenBerlinScenario;
import picocli.CommandLine;

import java.math.BigInteger;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

import static org.matsim.prepare.facilities.CreateMATSimFacilities.IGNORED_LINK_TYPES;

@CommandLine.Command(
	name = "init-location-choice",
	description = "Assign initial locations to agents"
)
@SuppressWarnings("unchecked")
public class InitLocationChoice implements MATSimAppCommand, PersonAlgorithm {

	/**
	 * Detour factor at a beeline distance of one kilometre: a trip of one kilometre as the crow flies is this much
	 * longer when it is actually travelled. Measured on the realized trips of a 1 % run (Berlin residents, all modes,
	 * sum of routed over sum of beeline distance per beeline distance group):
	 *
	 * <pre>
	 *   beeline distance   0-1 km   1-2 km   2-5 km   5-10 km
	 *   detour factor        1.57     1.49     1.43      1.37
	 * </pre>
	 * <p>
	 * The same measurement on the published v7.1 run gives 1.60 / 1.52 / 1.44 / 1.36, so this is a property of the
	 * network and the mode mix rather than of one run.
	 * <p>
	 * It is measured with the ruler the scenario itself uses, which is not a pure network distance: walk is
	 * teleported at a beeline factor of 1.3, and for the network modes the access and egress walk legs count into the
	 * distance of the trip. So the factor belongs to this routing configuration as much as to the road network, and
	 * has to be measured again if walk stops being teleported or access and egress are accounted differently.
	 */
	private static final double DETOUR_FACTOR_1KM = 1.52;

	/**
	 * How fast the detour factor falls with distance: {@code detour(d) = DETOUR_FACTOR_1KM * (d / 1000m)^-DETOUR_DECAY}.
	 * This power law fits the four measured points above to within 0.005, and extends to 1.31 at 20 km and 1.27 at 50 km.
	 */
	private static final double DETOUR_DECAY = 0.05;

	private static final Logger log = LogManager.getLogger(InitLocationChoice.class);

	/**
	 * The distance bounds of a trip are widened until the facilities within them are at least this share of all
	 * facilities of the activity type that are closer than the upper bound. Seen from central Berlin the share is 4 % and
	 * more within the covered area, and below 2 % where the bounds only reach its far edge.
	 */
	private static final double MIN_SHARE_WITHIN_BOUNDS = 0.03;

	@CommandLine.Option(names = "--input", description = "Path to input population.")
	private Path input;

	@CommandLine.Option(names = "--output", description = "Path to output population", required = true)
	private Path output;

	@CommandLine.Option(names = "--k", description = "Number of choices to generate", defaultValue = "5")
	private int k;

	@CommandLine.Option(names = "--commuter", description = "Path to commuter.csv", required = true)
	private Path commuterPath;

	@CommandLine.Option(names = "--berlin-commuter", description = "Home work commuter within Berlin", required = true)
	private Path berlinCommuterPath;

	@CommandLine.Option(names = "--facilities", description = "Path to facilities file", required = true)
	private Path facilityPath;

	@CommandLine.Option(names = "--network", description = "Path to network file", required = true)
	private Path networkPath;

	@CommandLine.Option(names = "--sample", description = "Sample size of the population", defaultValue = "0.25")
	private double sample;

	@CommandLine.Option(names = "--seed", description = "Seed used to sample locations", defaultValue = "1")
	private long seed;

	@CommandLine.Mixin
	private ShpOptions shp;

	private FacilityIndex facilities;

	private Long2ObjectMap<SimpleFeature> zones;

	private CommuterAssignment commuter;

	private Network network;

	private AtomicLong total = new AtomicLong();

	private AtomicLong warning = new AtomicLong();

	private ProgressBar pb;

	public static void main(String[] args) {
		new InitLocationChoice().execute(args);
	}

	/**
	 * Approximate the beeline distance of a trip from the distance it was reported to have been travelled. This is the
	 * distance a location has to be sampled at for the trip to it to come out the reported length, so it inverts
	 * {@code travelled = beeline * detour(beeline)}, which is a power law and has a power law as its inverse.
	 *
	 * @param travelDist travelled distance in km
	 * @return beeline distance in meters
	 */
	public static double beelineDist(double travelDist) {
		return 1000 * Math.pow(travelDist / DETOUR_FACTOR_1KM, 1 / (1 - DETOUR_DECAY));
	}

	static Coord rndCoord(SplittableRandom rnd, double dist, Coord origin) {
		double angle = rnd.nextDouble() * Math.PI * 2;

		double x = Math.cos(angle) * dist;
		double y = Math.sin(angle) * dist;

		return new Coord(RunOpenBerlinCalibration.roundNumber(origin.getX() + x), RunOpenBerlinCalibration.roundNumber(origin.getY() + y));
	}

	@Override
	public Integer call() throws Exception {

		if (shp.getShapeFile() == null) {
			log.error("Shape file with commuter zones is required.");
			return 2;
		}

		Network completeNetwork = NetworkUtils.readNetwork(networkPath.toString());
		TransportModeNetworkFilter filter = new TransportModeNetworkFilter(completeNetwork);
		network = NetworkUtils.createNetwork();
		filter.filter(network, Set.of(TransportMode.car));

		facilities = new FacilityIndex(facilityPath.toString(), OpenBerlinScenario.CRS);

		zones = new Long2ObjectOpenHashMap<>(shp.readFeatures().stream()
			.collect(Collectors.toMap(ft -> Long.parseLong((String) ft.getAttribute("ARS")), ft -> ft)));

		log.info("Read {} zones", zones.size());

		log.info("Using input file: {}", input);

		List<Population> populations = new ArrayList<>();

		for (int i = 0; i < k; i++) {

			log.info("Generating plan {} with seed {}", i, seed);

			commuter = new CommuterAssignment(zones, commuterPath, berlinCommuterPath, sample);

			Population population = PopulationUtils.readPopulation(input.toString());

			pb = new ProgressBar("Performing location choice " + i, population.getPersons().size());

			ParallelPersonAlgorithmUtils.run(population, Runtime.getRuntime().availableProcessors() - 1, this);

			populations.add(population);

			log.info("Processed {} activities with {} warnings", total.get(), warning.get());

			total.set(0);
			warning.set(0);
			seed += i;
		}

		Population population = populations.get(0);

		// Merge all plans into the first population
		for (int i = 1; i < populations.size(); i++) {

			Population pop = populations.get(i);

			for (Person p : pop.getPersons().values()) {
				Person destPerson = population.getPersons().get(p.getId());
				if (destPerson == null) {
					log.warn("Person {} not present in all populations.", p.getId());
					continue;
				}

				destPerson.addPlan(p.getPlans().get(0));
			}
		}

		PopulationUtils.writePopulation(population, output.toString());

		return 0;
	}

	@Override
	public void run(Person person) {

		Coord homeCoord = Attributes.getHomeCoord(person);
		long ars = (long) person.getAttributes().getAttribute(Attributes.ARS);

		// Reference persons are not assigned locations
		if (person.getAttributes().getAttribute(Attributes.REF_MODES) != null) {
			pb.step();
			return;
		}

		// Activities that only occur on one place per person
		Map<String, ActivityFacility> fixedLocations = new HashMap<>();

		int planNumber = 0;
		for (Plan plan : person.getPlans()) {
			List<Activity> acts = TripStructureUtils.getActivities(plan, TripStructureUtils.StageActivityHandling.ExcludeStageActivities);

			// keep track of the current coordinate
			Coord lastCoord = homeCoord;

			// Person specific rng, increment plan number for each plan
			SplittableRandom rnd = initRandomNumberGenerator(person, planNumber++);

			for (Activity act : acts) {

				total.incrementAndGet();

				if (Attributes.isLinkUnassigned(act.getLinkId())) {

					String type = act.getType();

					act.setLinkId(null);
					ActivityFacility location = null;

					// target leg distance in km
					double origDist = (double) act.getAttributes().getAttribute("orig_dist");

					origDist = adjustUnplausibleDistance(origDist, act.getAttributes().getAttribute("orig_duration"));

					// Distance will be reduced
					double dist = beelineDist(origDist);

					if (fixedLocations.containsKey(type)) {
						location = fixedLocations.get(type);
					}

					if (location == null && type.equals("work")) {
						// sample work commute
						location = sampleCommute(rnd, dist, lastCoord, (String) person.getAttributes().getAttribute(Attributes.ZONE), ars);
					}

					// These activity types can be assigned to any facility
					type = switch (type) {
						case "other", "transport" -> "all";
						default -> type;
					};

					if (location == null && facilities.index.containsKey(type)) {
						// Needed for lambda
						final Coord refCoord = lastCoord;

						// Try to find a facility within the distance bounds, and widen the bounds as long as they hold too few of
						// the facilities in reach. Bounds that lie mostly beyond the area covered by facilities only contain
						// its far edge, which would collect all the long trips. The lower bound drops with each step, down to
						// zero, so such trips end closer than reported instead.
						for (Double b : DoubleList.of(1, 1.2, 1.5, 1.8, 1.9, 2)) {
							List<AttributedActivityFacility> query = facilities.index.get(type).query(MGC.coord2Point(lastCoord).buffer(dist * (b + 0.2)).getEnvelopeInternal());

							double lower = lowerDistanceBound(dist, b);
							double upper = upperDistanceBound(dist, b);

							List<AttributedActivityFacility> res = new ArrayList<>();
							int inReach = 0;
							for (AttributedActivityFacility f : query) {
								double d = CoordUtils.calcEuclideanDistance(refCoord, f.getCoord());
								if (d > upper)
									continue;

								inReach++;
								if (d >= lower)
									res.add(f);
							}

							if (!res.isEmpty() && res.size() >= MIN_SHARE_WITHIN_BOUNDS * inReach) {
								location = res.get(FacilityIndex.sampleByWeight(res, AttributedActivityFacility::getOtherAttraction, rnd));
								break;
							}
						}
					}

					if (location == null) {
						// sample only coordinate if nothing else is possible
						// Activities without facility entry, or where no facility could be found
						Coord c = sampleLink(rnd, dist, lastCoord);
						act.setCoord(c);
						lastCoord = c;

						// An activity with type could not be put into correct facility.
						if (facilities.index.containsKey(type)) {
							warning.incrementAndGet();
						}

						continue;
					}

					if (type.equals("work") || type.startsWith("edu"))
						fixedLocations.put(type, location);

					act.setFacilityId(location.getId());
				}

				if (act.getCoord() != null)
					lastCoord = act.getCoord();
				else if (act.getFacilityId() != null)
					lastCoord = facilities.all.getFacilities().get(act.getFacilityId()).getCoord();

			}
		}

		pb.step();
	}


	/**
	 * Fix data errors in the reported distance. Some distances are unreasonably large.
	 */
	private static double adjustUnplausibleDistance(double dist, Object legDuration) {

		// Distances below are valid
		if (dist <= 250 || !(legDuration instanceof Double duration))
			return dist;

		double hours = duration / 60;

		// the distance needs to be traversable with 100km/h in the specified time
		return Math.min(dist, hours * 100);
	}

	/**
	 * Initializes random number generator with person specific seed.
	 */
	private SplittableRandom initRandomNumberGenerator(Person person, long planNumber) {
		BigInteger i = new BigInteger(person.getId().toString().getBytes());
		SplittableRandom rnd = new SplittableRandom(i.longValue() + seed * 31 + planNumber * 7);

		// warm up the random number generator
		for (int j = 0; j < 100; j++) {
			rnd.nextDouble();
		}

		return rnd;
	}

	/**
	 * Sample work place by using commute and distance information.
	 */
	private ActivityFacility sampleCommute(SplittableRandom rnd, double dist, Coord refCoord, String homeZone, long ars) {

		STRtree index = facilities.index.get("work");

		ActivityFacility workPlace = null;

		// Only larger distances can be commuters to other zones
		if (dist > 3000) {
			workPlace = commuter.selectTarget(rnd, ars, dist, MGC.coord2Point(refCoord), zone -> sampleZone(index, dist, refCoord, zone, rnd));
		}

		// Within Berlin, separate data for commute is used
		if (workPlace == null && ars == 110000000000L && homeZone != null) {
			workPlace = sampleBerlinWorkPlace(index, dist, refCoord, homeZone, rnd);
		}

		if (workPlace == null) {
			// Try selecting within same zone
			workPlace = sampleZone(index, dist, refCoord, (Geometry) zones.get(ars).getDefaultGeometry(), rnd);
		}

		return workPlace;
	}

	/**
	 * Sample a coordinate for which the associated link is not one of the ignored types.
	 */
	private Coord sampleLink(SplittableRandom rnd, double dist, Coord origin) {

		Coord coord = null;
		for (int i = 0; i < 500; i++) {
			coord = rndCoord(rnd, dist, origin);
			Link link = NetworkUtils.getNearestLink(network, coord);

			// Long distance trips that are too far away from the nearest network link are moved to the link itself
			double distToLink = CoordUtils.calcEuclideanDistance(coord, link.getCoord());
			if (dist > 30_000 && distToLink > 2000) {
				coord = link.getCoord();
			}

			if (!IGNORED_LINK_TYPES.contains(NetworkUtils.getType(link)))
				break;
		}

		return CoordUtils.round(coord);
	}

	/**
	 * Samples randomly from the zone.
	 */
	private ActivityFacility sampleZone(STRtree index, double dist, Coord refCoord, Geometry zone, SplittableRandom rnd) {

		List<AttributedActivityFacility> query = index.query(MGC.coord2Point(refCoord).buffer(dist * 1.2).getEnvelopeInternal());

		query = query.stream().filter(f -> checkDistanceBound(dist, refCoord, f.getCoord(), 1)).collect(Collectors.toList());

		return FacilityIndex.sampleByWeightWithRejection(query, f -> zone.contains(MGC.coord2Point(f.getCoord())), AttributedActivityFacility::getWorkAttraction, rnd);
	}

	/**
	 * Samples randomly incorporating zone weight and work attraction.
	 */
	private ActivityFacility sampleBerlinWorkPlace(STRtree index, double dist, Coord refCoord, String homeZone, SplittableRandom rnd) {

		List<AttributedActivityFacility> query = index.query(MGC.coord2Point(refCoord).buffer(dist * 1.2).getEnvelopeInternal());

		query = query.stream()
			.filter(f -> f.getZone() != null)
			.filter(f -> checkDistanceBound(dist, refCoord, f.getCoord(), 1))
			.collect(Collectors.toList());

		if (query.isEmpty())
			return null;

		int idx = FacilityIndex.sampleByWeight(query,
			f -> f.getWorkAttraction() * commuter.getZoneWeight(homeZone, f.getZone()), rnd);

		return query.get(idx);
	}

	/**
	 * General logic to filter coordinate within target distance.
	 */
	private boolean checkDistanceBound(double target, Coord refCoord, Coord other, double factor) {
		double dist = CoordUtils.calcEuclideanDistance(refCoord, other);
		return dist >= lowerDistanceBound(target, factor) && dist <= upperDistanceBound(target, factor);
	}

	/**
	 * The bounds are a percentage of the target distance, widened by a constant that is needed for trips with low base
	 * distance.
	 */
	private static double lowerDistanceBound(double target, double factor) {
		return target * 0.8 * (2 - factor) - (factor - 0.95) * 1000;
	}

	private static double upperDistanceBound(double target, double factor) {
		return target * 1.15 * factor + (factor - 0.95) * 1000;
	}

}
