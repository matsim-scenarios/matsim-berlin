# Elasticity dashboards and runs

`ElasticitiesAnalysis` and `ElasticitiesDashboard` provide the shared report for price and
speed experiments. The dashboard is titled **Elasticities** and writes CSVs under
`analysis/elasticities/` in its report directory. Price reports are the default; add `--speed`
for speed reports. Keep each experiment set in its own report directory.

The monetary experiment launchers are `calculateElasticities.sh` and
`calculateElasticitiesDsim.sh`; the report-only launcher is
`createElasticitiesDashboard.sh`. Rebuild the JAR when switching to the renamed analysis class.

## Speed elasticities

Speed experiments use the same person-trip counting and demographic dashboard as the price
experiments. Bike changes its vehicle type's `maximumVelocity`; walking changes `teleportedModeSpeed`.
Car multiplies `freespeed` only on links whose allowed modes contain `car`, leaving all other
links unchanged. The dashboard calls this **Car free-flow**. This changes a shared link parameter:
buses, bikes or other vehicles on those same links may also be affected. Congestion and vehicle
caps can still limit actual speeds. Walking changes can also affect PT access, egress and transfers.

Build with Java 25+: `./mvnw clean package -DskipTests`. The scripts default to
`matsim-berlin-7.2-SNAPSHOT-v7.1.1-153-g7d25452.jar`, which includes `--reset-routes`.
Upload this shaded JAR and the updated jobscript alongside the scenario config on the cluster.
Set `jar`/`RUN_JAR` if using a different filename. Then submit one of:

```bash
sbatch calculateSpeedElasticities.sh
sbatch calculateSpeedElasticitiesDsim.sh
```

The scripts are in `src/main/sh/`. They load `java/openjdk25` automatically and use
`berlin-v7.2-pre-2.1-1pct.config.xml` or `berlin-v7.2-pre-2.1-1pct-dsim.config.xml` by default.
`RUN_CONFIG` and `JAVA_MODULE` override those settings. The DSim script includes its required
JVM export. Scenario settings, prices and calibrated input plans are retained, with stored routes
and leg travel times reset as described below.

To add uniform person-specific bike and walk preferences, rebuild the JAR with the new
`--walk-bike-taste-range` option and pass the bounds to either speed launcher:

```bash
RUN_JAR=/path/to/rebuilt-matsim-berlin.jar RUN_DIR=output/speed-elasticities-dsim-uniform-3 \
sbatch calculateSpeedElasticitiesDsim.sh --walk-bike-taste-range=-3,3
```

Use `--walk-bike-taste-range=-4,4` for a wider range. These are additive offsets in utils to
the existing **mode constants**, with separate draws for bike and walk. Only `subpopulation=person`
agents receive new values. The runner stores them in `modeTasteVariations` and enables native
`tasteVariations` scoring for persons, preserving income-dependent scoring and other taste entries.
It updates the existing scoring parameter set; no scoring settings are copied. The configs' existing
`excludeSubpopulations` entries keep commercial and freight agents excluded.
Without the option, nothing is generated or enabled. Extra runner options are passed to every
simulation task, including the base; use the same options when retrying individual tasks.
Use a fresh `RUN_DIR` for each range to keep experiment sets separate.

The draws follow the pseudo-random generator and warm-up approach from Rakow's Section 4.3.1:
XoRoShiRo128++, a global seed and a context-specific 64-bit seed, and 100 discarded initial draws,
as implemented in MATSim's `PseudoRandomScorer`. Here the context is **person + mode**, because
these are person-level mode constants; Algorithm 6's origin-activity component is for trip errors.
Thus a person's preferences stay fixed across trips, plans, iterations, population ordering and
the base/experiment runs when the global random seed is unchanged. The values are written with
the output population and can be inspected in `person_util_variations.csv.gz` (effective constants).

Near the top of either script, edit:

```bash
modes=(bike car walk)
factors=(0.9 1.1)
```

The default `#SBATCH --array=0-6` produces seven runs: task 0 is the continued base;
tasks 1/2/3 are bike/car/walk ×0.9, and tasks 4/5/6 are bike/car/walk ×1.1. For different
lists, the largest array ID is `number of modes * number of factors`. Factors must be
finite and greater than zero. Bike's vehicle maximum speed must be finite and positive.
Car's unlimited vehicle maximum is retained: its factor applies to the network's finite
free-flow speeds. Car preparation requires a static network containing links that allow car.

`PrepareSpeedExperiment` writes a modified network, bike vehicle file or walk-speed overrides under
`<RUN_DIR>-inputs/`. The normal Berlin runner then runs the simulation; a custom simulation
run class is not required. The source config and vehicle file are preserved. SVN credentials
use the normal `MATSIM_HTTP_USER` and `MATSIM_HTTP_PASSWORD` environment variables.

Every speed run, including the base, passes `--reset-routes car,ride,walk,bike` to the normal
Berlin runner. It clears routes and leg travel times for these modes in **all retained plans**
after loading the scenario. MATSim's initial preparation reroutes affected plans using the current
network, vehicles and routing speeds before simulation, including any PT trips in those plans.
This prevents teleported bike, ride and walk legs from keeping faster times from the original
calibration when a speed is reduced. Car is simulated on the network and already responds to
changed link speeds, but its routes are reset too. Persons, plan choices, activities and input
files are retained. The option is off for ordinary Berlin runs unless explicitly supplied.

Results go to `output/speed-elasticities-rerouted/` or `output/speed-elasticities-dsim-rerouted/`, with
`base/`, `bike-0.9/`, `car-0.9/`, etc. as separate run directories. `RUN_DIR` changes the
parent. Existing run directories are refused before simulation; move an old failed directory
outside the parent before retrying. Submitting, for example, `sbatch --array=2 <script>`
retries only car ×0.9 and also queues the comparison report for all expected runs.

After all submitted tasks succeed, one small dependent report job writes `dashboard-1.yaml`
in the parent, with CSVs under `analysis/elasticities/`. Elasticity is
`(trips / base_trips - 1) / (speed / base_speed - 1)`, including responses of all passenger
modes and the existing demographic groups. Zero base demand, unchanged speeds and multiple
speed changes receive blank elasticities with a status. Changed monetary parameters are rejected.
The report reads the saved configs, persons, trips, **output vehicles and output networks**;
speed factors come from actual values, not run-directory names. It checks that every car-allowed
link uses the same multiplier, other link speeds are unchanged, and link connectivity, lengths,
capacities, lanes and allowed modes match. The car values in `speeds.csv` are length-weighted
mean free-flow speeds on car-allowed links; their ratio equals that common multiplier.
It includes the speed parameters in km/h and observed door-to-door trip speeds
(`sum(distance) / sum(travel time)`) as a separate
diagnostic when those trip columns are available. Observed speeds are not the denominator.

To regenerate a report without simulating, use `createSpeedElasticitiesDashboard.sh` and edit
its base, output and optional experiment directories, or use the simulation script's `--report`
mode with one small task:

```bash
sbatch --array=0 --cpus-per-task=1 --mem=4G --time=01:00:00 calculateSpeedElasticitiesDsim.sh --report
```

The standalone local command is:

```bash
java -cp matsim-berlin-7.2-SNAPSHOT-v7.1.1-153-g7d25452.jar org.matsim.analysis.ElasticitiesAnalysis --speed --output output/speed-elasticities-rerouted
```

`--base` and explicit experiment directories also work, just as in the price report.
Rerun the base and all six experiments after enabling route resets, using a fresh `RUN_DIR`.
Do not mix the previous results with runs that reset routes. For example:

```bash
sbatch calculateSpeedElasticitiesDsim.sh
```

Run the focused checks with `./mvnw -Dtest=OpenBerlinRouteResetTest,OpenBerlinTasteVariationTest,SpeedElasticitiesTest test` (Java 25+) and
`bash src/test/sh/calculateSpeedElasticitiesTest.sh` (fake Slurm/Java, no simulation).

## Standalone dashboard

Generate the dashboard from completed simulation outputs with `ElasticitiesAnalysis`.
The simulations use the normal `OpenBerlinScenarioWrapper`; no custom elasticity runner is needed.
Build a new shaded JAR with JDK 25+ (`./mvnw clean package -DskipTests`).

On the cluster, use `src/main/sh/createElasticitiesDashboard.sh`. Set `jar`, `base`,
`output`, and the `experiments` array near the top of the script, then submit:

```bash
sbatch createElasticitiesDashboard.sh
```

The defaults use `matsim-berlin.jar` and discover completed runs under `output/elasticities`,
with `output/elasticities/base` as the baseline. Leave `experiments` empty for discovery, or
fill it with your experiment directories. `RUN_JAR`, `RUN_DIR`, and `BASE_RUN` can override
the corresponding settings. The script loads `java/openjdk25` by default; `JAVA_MODULE`
overrides that module name. It requests one CPU and 4 GB RAM and only generates the report.
The same script works with QSim and DSim results. Relative paths resolve from the directory
where you submit. Copy the script there and make the newly built JAR and completed outputs
available on the cluster.

For local execution, the equivalent Java command is:

```bash
java -Xmx2G -Dmatsim.preferLocalDtds=true -cp "$jar" org.matsim.analysis.ElasticitiesAnalysis \
  --base /runs/reference \
  --output /reports/elasticities \
  /runs/car-cheaper /runs/car-dearer /runs/pt-cheaper /runs/pt-dearer
```

`--base` selects the baseline output directory; the positional arguments select experiment output
directories. Their names are arbitrary; repeated folder names are distinguished by their full paths.
Each needs its saved `output_config.xml`,
`output_persons.csv`, and `output_trips.csv` (with any normal run prefix and supported compression).
The saved configs determine the price changes; no factors or simulation options are needed for the report.
Use a report directory separate from the input run directories. Their files and dashboards remain unchanged.

For an existing experiment folder containing `base/` and the experiment outputs, automatic discovery
still works:

```bash
java -Xmx2G -Dmatsim.preferLocalDtds=true -cp "$jar" org.matsim.analysis.ElasticitiesAnalysis \
  --output output/elasticities
```

Both commands write one `dashboard-1.yaml` and the comparison CSV files under the report directory.
They only post-process completed results.

## Simulation jobscripts

The QSim and DSim jobscripts read the original monetary values from the config using Python 3's
standard library, multiply them by the selected factor, and pass them to the normal Berlin runner
as `--config:scoring.scoringParameters[...].modeParams[...]` overrides. These are applied after
Berlin's config setup. Each scoring group's original values are scaled separately. The source
config and its relative input paths are retained, and other monetary parameters stay unchanged.
No Python packages or custom Java runner are required. Python 3 must be on the job's `PATH`.

Use any non-negative finite factor in the script's `factors` array:
0.9 reduces the cost by 10%, 1.1 increases it by 10%, 1.6 by 60%, and 2 doubles it.
All other settings and input plans come from the normal scenario setup and config.
The Berlin default dashboards are unchanged. The standalone command generates the comparison report.

Array task 0 starts the base with all factors at 1.0. It runs again from the config's `inputPlansFile`
with unchanged costs, writing to `output/elasticities/base` on Slurm. For a continued base, that
config must already reference calibrated output plans, as the supplied v7.2-pre-2.1 1% QSim config does.
Iteration numbers and the run length come from the config; this does not restore a checkpoint.

For Slurm, use `src/main/sh/calculateElasticities.sh` and adjust the resource directives for
your cluster. Use `RUN_JAR` and `RUN_CONFIG` to select the newly built shaded JAR and
`berlin-v7.2-pre-2.1-1pct.config.xml` (QSim). Both jobscripts load `java/openjdk25` automatically;
`JAVA_MODULE` can select another module. For example, submit from the repository root:

```bash
RUN_JAR=/path/to/newly-built-matsim-berlin.jar \
RUN_CONFIG=input/v7.2-pre-2.1/berlin-v7.2-pre-2.1-1pct.config.xml \
JAVA_MODULE=java/openjdk25 \
sbatch src/main/sh/calculateElasticities.sh
```

If you copy the script into your experiment directory, use `sbatch calculateElasticities.sh`
there with the same environment variables. Relative JAR, config, and output paths resolve from
the directory where you submit. The script checks that the JAR and config are readable and that
the selected Java is version 25 or newer. It uses Java from `PATH` after loading the module,
even if an inherited `JAVA_HOME` points to an older version.

This submits five array tasks: base, car ×0.9, PT ×0.9, car ×1.1, and PT ×1.1. Each task gets
the resources in the `#SBATCH` directives. To test 1.1, 1.6, and 2 instead, set
`factors=(1.1 1.6 2)` and `#SBATCH --array=0-6`; that submits seven tasks including the base.
By default, car experiments change only `monetaryDistanceRate`. To scale car's distance rate
and `dailyMonetaryConstant` together, set `car_daily_costs` to `true` near the top of either
the QSim or DSim jobscript, or submit with `CAR_DAILY_COSTS=true`:

```bash
CAR_DAILY_COSTS=true JAVA_MODULE=java/openjdk25 sbatch calculateElasticities.sh
```

This still submits five runs: the unchanged base, car distance + daily costs ×0.9, PT daily
costs ×0.9, car distance + daily costs ×1.1, and PT daily costs ×1.1. Both car parameters use
the same factor; PT experiments leave car costs unchanged. `CAR_DAILY_COSTS=false` keeps
distance-only car experiments. A zero daily constant remains zero when multiplied.
Use a freshly built JAR for the updated dashboard calculation. Use separate `RUN_DIR` values
for the two experiment sets.

Task 0 also queues one small report job running `ElasticitiesAnalysis`, with an `afterok`
dependency on the entire array.
The report script is submitted directly to Slurm, so it works with a copied or renamed launcher.
No second submission command is needed. If a simulation fails, the dependent report job is
cancelled. If report submission itself fails, task 0 logs the error and continues the base
simulation; submit the report manually after all runs finish. The report uses one CPU, 4 GB RAM,
and a 2 GB JVM heap, with the simulation's partition and account.

Logs go to `elasticities-<array-job>_<task>.log`. The jobscript selects a `base` or `car-<factor>_pt-<factor>` subdirectory
under the configured output directory (or the parent directory supplied with `--output`).
Changing car's daily constant adds `_carDaily-<factor>` to the experiment folder name.
The Slurm job sets that parent directory to `${RUN_DIR:-output/elasticities}`.
Use a fresh `RUN_DIR` for another submission. `RUN_MEMORY` defaults to `46G`.
`RUN_JAR` and `RUN_CONFIG` can override the paths without editing the script.
Export SVN credentials if required by the config's inputs.

For DSim, use `src/main/sh/calculateElasticitiesDsim.sh`. It defaults to
`berlin-v7.2-pre-2.1-1pct-dsim.config.xml` and `output/elasticities-dsim`. Put the newly built
JAR, DSim config, and script in your cluster experiment directory and submit:

```bash
RUN_JAR=/path/to/newly-built-matsim-berlin.jar JAVA_MODULE=java/openjdk25 \
sbatch calculateElasticitiesDsim.sh
```

From the repository root, set
`RUN_CONFIG=input/v7.2-pre-2.1/berlin-v7.2-pre-2.1-1pct-dsim.config.xml` and use the script's
`src/main/sh/` path. The DSim script adds
`--add-exports=java.base/jdk.internal.misc=ALL-UNNAMED` before the Java main class and submits
the same five runs and automatic report. DSim logs use `elasticities-dsim-<array-job>_<task>.log`.
The supplied DSim config uses `bisect` partitioning. If you change it to `metis`, load
`module load metis-5.1` before submitting. Use `createElasticitiesDashboard.sh` for
report-only jobs on the DSim outputs.

## Comparison dashboard

After all runs succeed, open the shared experiment directory in SimWrapper. It contains one
`dashboard-1.yaml` titled **Elasticities**, with an overview and tabs for age, income,
employment, economic status, and zone. Only agents with `subpopulation=person` are included;
truck and freight modes are excluded. Existing dashboards inside individual runs are retained.

The report joins each run's saved `output_persons.csv` and `output_trips.csv` (including `.gz`
and `.zst` files) and counts person trips. It reuses MATSim's `Category` classifier and the bins in
`mode_share_per_group_dist_ref.csv`, as used by Berlin's Trips dashboard. Missing or unmatched
attributes appear as **Unknown**. The normalized demographic share files cannot supply absolute counts.
There are no additional ID or spatial filters on the person subpopulation.

The saved output configs provide the monetary parameters. Elasticity is
`(trips / base_trips - 1) / (cost_factor - 1)` per mode and demographic group, including
own-price and cross-price responses. The overview uses pooled person counts, without averaging
subgroup elasticities. Counts are simulated trips, without sample expansion.
When both car cost components use the same multiplier, the denominator is their common
percentage change (e.g. -10%, not -20%). This is the response to scaling both car components;
distance-only experiments remain distinguishable in the chart labels and monetary values table.

Full-width charts use short labels such as **Car +10%** and **PT -10%**. Every tab's charts and
tables include all observed passenger modes, including bike, car, PT, ride, and walk. Only car
and PT prices are changed; responses of other modes are cross-price effects. Tables show
absolute base and experiment trip counts, the absolute trip difference, percentage changes,
and elasticity. The overview also contains the actual car distance rates (EUR/km), car daily
monetary constants (EUR/day), and PT daily
monetary constants (EUR/day), including their base values. These retain the scoring parameters'
sign convention, where negative values are costs. Percentages are displayed to two decimal
places and elasticities to three; calculations use full precision.

Zero baseline demand, unchanged prices, simultaneous car and PT price changes, and unequal
multipliers for the two car components have blank elasticities with
an explanatory status. The report checks that starting plans, seeds, iteration ranges, sample/capacity
factors, and unrelated monetary parameters agree. Missing or incompatible inputs fail the report.

All results are downloadable in `analysis/elasticities/elasticities.csv`; each dashboard tab
also has its own `group-<index>.csv`, and monetary values are in `prices.csv`. To regenerate
the report for existing results without simulating:

```bash
java -Xmx2G -Dmatsim.preferLocalDtds=true -cp "$jar" org.matsim.analysis.ElasticitiesAnalysis \
  --output output/elasticities
```

On Slurm, configure `createElasticitiesDashboard.sh` with the same JAR and completed
run directories, then submit it:

```bash
sbatch createElasticitiesDashboard.sh
```

Report-only mode reads the saved results and does not require the original input config.
The launcher regression checks use fake Slurm and Java commands and run locally with
`bash src/test/sh/calculateElasticitiesTest.sh`. Add `calculateElasticitiesDsim.sh`
as the first argument to check the DSim launcher, including the JVM export in simulations
and report jobs.

Run the report checks with JDK 25+: `./mvnw -Dtest=ElasticitiesReportTest test`.

To generate a dashboard preview without simulating, run
`ElasticitiesReportTest.standaloneCommandGeneratesDashboardFromNormallyNamedRuns` in IntelliJ, or:

```bash
./mvnw '-Dtest=ElasticitiesReportTest#standaloneCommandGeneratesDashboardFromNormallyNamedRuns' test
```

Open `test/output/org/matsim/analysis/ElasticitiesReportTest/standaloneCommandGeneratesDashboardFromNormallyNamedRuns/comparison`
in SimWrapper. The test retains `dashboard-1.yaml`, its CSV files, and three synthetic runs (base, car -10%, and PT -10%).
This is a preview with invented trip counts, not Berlin simulation results. Rerunning this test replaces its preview directory.
