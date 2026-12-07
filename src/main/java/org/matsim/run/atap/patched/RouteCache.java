package org.matsim.run.atap.patched;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Identifiable;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.api.core.v01.population.PlanElement;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.run.atap.AtapModeConfigGroup;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.router.FallbackRoutingModule;
import org.matsim.core.router.RoutingModule;
import org.matsim.core.router.RoutingRequest;
import org.matsim.core.router.TripRouter;
import org.matsim.facilities.Facility;

import com.google.inject.Inject;
import com.google.inject.Provider;
import com.google.inject.Singleton;

/**
 * A cache of routing results for routing modes whose result is a function of the request. Key: routing mode, origin and
 * destination (facility id, else link id and coord), departure time (exact), person, trip attributes. A hit returns a
 * deep copy of the routing module's result; the stored template is a deep copy taken right after the module returned.
 * Why: ATAP routes many candidate plans per iteration (the cheap strategy rounds and the repair rounds), and most of
 * their routing requests repeat; caching them shortens the strategy runs of a replanning by about a third at 10 %
 * Berlin.
 * <p>
 * {@code atapMode.routeCacheModes} (default pt, walk): modes whose router does not depend on the iteration (pt on the
 * fixed schedule, walk teleported), kept across ATAP replannings in two generations (an entry not requested during a
 * whole replanning is dropped). {@code atapMode.routeCacheIterationModes} (default bike): modes routed on the run's
 * travel times, cached only within one replanning, i.e. under one set of travel times. A mode belongs in neither if its
 * router can return different results for the same request. {@link #startIteration()} is called by this package's
 * {@link EmulationEngine} at the start of each replanning. With both empty, nothing is cached and {@link
 * org.matsim.run.atap.AtapMode} does not bind {@link TripRouterProvider}.
 * <p>
 * The cache wraps the routing modules of a {@link TripRouter} that {@link TripRouterProvider} builds (bound for
 * TripRouter in place of core's binding); TripRouter only adds the routing mode to the legs of the module's result, so
 * the trips are the same as without the cache. <b>General patch</b>, but for core, not for ATAP: any MATSim run repeats
 * most of its routing requests; it pays off most where many candidate plans are routed per iteration, as in ATAP.
 */
@Singleton
public final class RouteCache {

	private static final Logger log = LogManager.getLogger(RouteCache.class);

	private final Set<String> runModes;
	private final Set<String> iterationModes;

	@Inject
	RouteCache(final Config config) {
		final AtapModeConfigGroup c = ConfigUtils.addOrGetModule(config, AtapModeConfigGroup.class);
		this.runModes = Set.copyOf(c.routeCacheModes);
		this.iterationModes = Set.copyOf(c.routeCacheIterationModes);
	}

	/** Whether the run asks for a cache. */
	public static boolean configured(final Config config) {
		final AtapModeConfigGroup c = ConfigUtils.addOrGetModule(config, AtapModeConfigGroup.class);
		return !c.routeCacheModes.isEmpty() || !c.routeCacheIterationModes.isEmpty();
	}

	record Key(String mode, String origin, String destination, long departureBits, Id<Person> person, String attributes) {
	}

	private volatile Map<Key, List<PlanElement>> current = new ConcurrentHashMap<>();
	private volatile Map<Key, List<PlanElement>> previous = new ConcurrentHashMap<>();
	private final LongAdder hits = new LongAdder(), misses = new LongAdder();

	public boolean isEnabled() {
		return !this.runModes.isEmpty() || !this.iterationModes.isEmpty();
	}

	boolean caches(final String mode) {
		return this.runModes.contains(mode) || this.iterationModes.contains(mode);
	}

	/** A trip end as a key: facility id if there is one, else link id and coord. */
	private static String place(final Facility f) {
		if (f instanceof Identifiable<?> i && i.getId() != null) {
			return "f" + i.getId();
		}
		return "l" + f.getLinkId() + "|" + f.getCoord();
	}

	private static Key key(final String mode, final RoutingRequest request) {
		final Person person = request.getPerson();
		return new Key(mode, place(request.getFromFacility()), place(request.getToFacility()),
				Double.doubleToLongBits(request.getDepartureTime()), person == null ? null : person.getId(),
				request.getAttributes() == null ? "" : request.getAttributes().toString());
	}

	/** A copy of the cached result, or null. */
	private List<PlanElement> get(final Key key) {
		List<PlanElement> t = this.current.get(key);
		if (t == null && this.runModes.contains(key.mode())) {
			t = this.previous.get(key);
			if (t != null) {
				this.current.putIfAbsent(key, t);
			}
		}
		if (t == null) {
			this.misses.increment();
			return null;
		}
		this.hits.increment();
		return copy(t);
	}

	private void put(final Key key, final List<? extends PlanElement> routerResult) {
		this.current.putIfAbsent(key, copy(routerResult));
	}

	/**
	 * Deep copy as MATSim copies plans (PopulationUtils.copyFromTo(Plan, Plan, true): legs with cloned routes,
	 * interaction activities as interaction activities, attributes copied), through a temporary plan because
	 * InteractionActivity is package-private.
	 */
	private static List<PlanElement> copy(final List<? extends PlanElement> elements) {
		final Plan in = PopulationUtils.createPlan();
		in.getPlanElements().addAll(elements);
		final Plan out = PopulationUtils.createPlan();
		PopulationUtils.copyFromTo(in, out, true);
		return new ArrayList<>(out.getPlanElements());
	}

	/** A new ATAP replanning: run-wide modes move to the old generation, iteration modes are dropped. */
	public void startIteration() {
		if (!this.isEnabled()) {
			return;
		}
		final Map<Key, List<PlanElement>> prevNext = new ConcurrentHashMap<>();
		for (Map.Entry<Key, List<PlanElement>> e : this.current.entrySet()) {
			if (this.runModes.contains(e.getKey().mode())) {
				prevNext.put(e.getKey(), e.getValue());
			}
		}
		log.warn(String.format("route cache: %d hits, %d misses since the last replanning; %d entries kept (run-wide modes %s), iteration modes %s dropped",
				this.hits.sum(), this.misses.sum(), prevNext.size(), this.runModes, this.iterationModes));
		this.hits.reset();
		this.misses.reset();
		this.previous = prevNext;
		this.current = new ConcurrentHashMap<>();
	}

	private final class CachingRoutingModule implements RoutingModule {

		private final String mode;
		private final RoutingModule delegate;

		CachingRoutingModule(final String mode, final RoutingModule delegate) {
			this.mode = mode;
			this.delegate = delegate;
		}

		@Override
		public List<? extends PlanElement> calcRoute(final RoutingRequest request) {
			final Key key = key(this.mode, request);
			final List<PlanElement> cached = get(key);
			if (cached != null) {
				return cached;
			}
			final List<? extends PlanElement> result = this.delegate.calcRoute(request);
			if (result != null) { // null: TripRouter asks the fallback module, as without the cache
				put(key, result);
			}
			return result;
		}
	}

	/**
	 * Core's TripRouter (same routing modules in the same order, the default fallback module), with the cached modes'
	 * routing modules behind the cache.
	 */
	public static final class TripRouterProvider implements Provider<TripRouter> {

		private final Map<String, Provider<RoutingModule>> routingModuleProviders;
		private final Config config;
		private final RouteCache cache;

		@Inject
		TripRouterProvider(final Map<String, Provider<RoutingModule>> routingModuleProviders, final Config config,
				final FallbackRoutingModule fallbackRoutingModule, final RouteCache cache) {
			// TripRouter.Builder always uses core's default fallback module
			if (!fallbackRoutingModule.getClass().getName().equals("org.matsim.core.router.FallbackRoutingModuleDefaultImpl")) {
				throw new IllegalStateException("route cache: the run binds its own FallbackRoutingModule ("
						+ fallbackRoutingModule.getClass().getName() + "), which the cached TripRouter would not use");
			}
			this.routingModuleProviders = routingModuleProviders;
			this.config = config;
			this.cache = cache;
		}

		@Override
		public TripRouter get() {
			final TripRouter.Builder builder = new TripRouter.Builder(this.config);
			for (Map.Entry<String, Provider<RoutingModule>> e : this.routingModuleProviders.entrySet()) {
				final RoutingModule module = e.getValue().get();
				builder.setRoutingModule(e.getKey(),
						this.cache.caches(e.getKey()) ? this.cache.new CachingRoutingModule(e.getKey(), module) : module);
			}
			return builder.build();
		}
	}
}
