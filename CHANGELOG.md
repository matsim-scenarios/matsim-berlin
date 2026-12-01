# Changelog

All notable changes to this project will be documented in this file. 

### 7.2 (unreleased)
- Scoring reverted to the **v6.4 model**, reimplemented on top of MATSim core features (#222)
  - The estimated MXL scoring of v7.0/v7.1 and the package `run.scoring.experimental` have been removed
  - Removed as well: `BerlinScoringFunctionFactory`, `BerlinScoringModule`, `PrepareTasteVariations`, `OpenBerlinChoiceExperiment`
  - Per-person mode constant variations are drawn in a pipeline step (`DrawModeConstantVariations`) instead of as a side effect inside the run
  - The calibration uses the same scoring as the scenario
  - `OpenBerlinScenario` cleaned up: parameter adaptation and vehicle manipulation removed, emissions config group added
- **Typical durations per person** instead of duration-binned activity types
  - Each person carries the typical durations of their activities in the attribute `typicalDurations`, so they also reach the experienced plans
  - Scored via the core option `scoring.typicalDurationSource` (matsim-libs #5220); persons without own durations fall back to the activity type's value
  - New preprocessing steps: `EndTimeToDuration`, `SplitWrapAroundActivities`, `RescheduleLatePlans`, `MoveTypicalDurationsToPerson`
  - `TypicalDurations`, `PersonTypicalDurationCalculator`, `BerlinScoringConfigGroup` and `--allow-config-typical-durations` removed
- Replanning
  - Plan selection uses **ChangeExpBeta** (the MATSim default) again; the pseudo-random trip error term is disabled. BestScore remains available via `--plan-selector`
  - Time mutation: no duration mutation, no initial end time anchor, clamped at the end of the day
  - Unselected plans are no longer removed
  - Score explanation and plan inheritance enabled (#200)
- **dsim** replaces qsim (#223)
  - Used by the cadyts run, the ASC calibration and the generated run configs; the dsim module mirrors the qsim capacity factors
  - Partitioning in the v7.2-pre-2.1 dsim config set to `bisect`
  - Cadyts scale factor under dsim set to 1.5 (comparable congestion to qsim at 3.2)
- Calibration pipeline (Makefile) produces **v7.2** end to end
  - ASC calibration integrated; `make prepare` is an alias of `prepare-asc-calibration`
  - `input/run-config-template.xml` is the run config template; `prepare write-run-config` writes the calibrated mode constants into it
  - The pipeline is parameterized by sample size; it is built at 25 % and downsampled to the target sample, because jsprit and cadyts do not scale down
  - ASC calibration: constant learning rate 0.25, at most 0.4 change per trial, starting from the v6.4 constants for 1 %, 3 % and 10 %
  - Cadyts: commercial car and van agents get the same weight as persons; reroute share 0.1; count scale factor fixed
  - Commercial traffic: gravity model resistance of v7.1, one plan per tour, cadyts input from commercial traffic v7.0
  - Long-haul freight fixed and sampled with mode `freight`; freight config moved to `input/freight-config.xml`
  - Routes of the generated traffic are cleared after generation (they used illegal links)
- Population and facilities
  - `init-location-choice` samples from the facilities at the target distance (before, trips came out at 50–75 % of their SrV length) and takes the sample size into account; the detour factor is read from the network
  - Facilities: boolean gpkg columns are passed to the attraction models; the run fails on features the models cannot get
- Network: OSM filtering runs in-process with the osmosis libraries from the pom (0.49.2) instead of an external `osmosis` installation
- Vehicles and emissions
  - HBEFA vehicle types fixed, incl. engine information for `ride` (#201, #222); new `input/v7.0/berlin-v7.0-vehicleTypes-hbefaFixed.xml`
  - Emissions module added to the run config template
- Analysis and dashboards
  - New `AgentWiseComparison`: per-agent welfare comparison of a policy run against a base run (utils and EUR, split by score components)
  - New `CommercialTourAnalysis` and `CommercialOdMatrixAnalysis`
  - New `BerlinSimWrapperRunner` (#196, #197)
  - Dashboard "Trips (calibration)" compares against the SrV reference
- Input data and configs
  - Pipeline inputs are tracked with DVC; DVC version pinned
  - New run configs: `input/v7.2-pre-2.1/` (1 %, 1 % dsim) and `input/v7.2-pre-3/` (1 %, 3 %, 10 %)
  - Removed: `input/v6.0` to `input/v6.4`, the v7.0 config and DRT config, `mode_params_estimated.yaml`, the v7.1 configs. They do not match the current code. The v7.0 shapes and vehicle types remain
  - `OpenBerlinScenarioWrapperTest` runs the v7.2-pre-2.1 config from shared-svn; CI passes the VSP login from the repository secrets
- Build
  - Java 21 → 25; MATSim `2026.0-PR3947` → `2027.0-PR5248`
  - `bicycle` contrib dependency removed; `protobuf-java` pinned to 4.35.1
  - Dependency updates: poi-ooxml 5.5.1, osm4j-pbf 1.4.1, commons-statistics-distribution 1.3, commons-rng-simple 1.7, jacoco 0.8.14
  - Checkstyle disabled
  - Python 3.12; Python packages and SUMO from one `requirements.txt`
  - Removed scripts: `calibrate_dist.py`, `calibrate_groups.py`, `runEval.sh`, `computeChoices.sh`, `runCalib.sh`

### 7.0 (2025-11)
- Major update to scoring function and parameters
  - The scoring now uses **tasteVariations** which assumes that each agent has a random preference towards each transport mode
  - Parameters of the scoring function and taste distributions have been estimated based on the survey data SrV2018
  - This approach uses **PseudoRandomScoringModule** to generate explicit random utility terms together with the **BestScore** plan selector to be consistent with random utility maximization theory
  - More details of this approach are described in the dissertation _From Data to Simulation: Advanced Methods for Agent-Based Transport Modeling and Mode Choice Calibration_
  
- Network: For links where traffic counts are available, the capacity is set to the daily maximum

### 6.4 (2025-01)
- Improved facility locations
  - OSM tag filtering has been improved to reduce number of wrongly assigned facility types
- Update work location assignment within Berlin
  - Work locations now use weighted sampling during location choice
  - The weight is based on an attraction factor and zone specific probabilities determined from survey data
- Updated GTFS schedule
  - The schedule is now based on the 2024-11-19
  - Note that there are major changes how stops and links between them are created
    - Stops having the same gtfs parent_id and route types are merged together, allowing agents to find better PT connections
    - The PT network is created with loop links (on each PT stop) instead of duplicating stops, which also improves connections
    - The Berlin Ringbahn is manually adjusted so that each train drives multiple loops the whole day
- New income calculation
  - In previous versions income was used directly as household income from the survey data
  - Now, the income is calculated as personal equivalent income, which is the household income divided by equivalent household size
    - See https://en.wikipedia.org/wiki/Equivalisation
  - Corresponding attributes have been added to the population file
- Bike mode updated and recalibrated
  - Bike is now routed on the network, which results in more realistic travel distances
  - Bikes are not simulated on the network, and no link events generated yet. This will likely be added in future versions.
  - The road network includes bike infrastructure and corresponding attributes
  - The bike infrastructure is not fully complete yet, and has to be carefully evaluated first for bike centric studies
  - The avg. bike speed has been set to match SrV2018 survey data (~10.3 km/h)
- New dashboards 
  - PT Transit viewer
  - Emissions
  - Noise 

### 6.3 (2024-07)
- Include additional trip analysis and updated dashboard
  - Mode share is now analyzed by age, income, employment, economic_status
- Updated population, which now include reference modes for certain persons
 - The reference modes represent modes that a person has actually used in reality
 - Allows to evaluate the quality of the model in terms of mode choice
- ReplanningAnnealer module is now activated by default

### 6.2 (2024-06)
- Updated network and gtfs schedule
    - Network is now based on late 2022 osm data
    - PT schedule is based in mid 2023, earlier data of this feed was not available
    - The network conversion now uses a SUMO converter, a microscopic representation of the network will be available as well
    - Free speed of the network has been calibrated as described in the paper "Road network free flow speed estimation using microscopic simulation and point-to-point travel times"
- Walking speed increased to match reference data
- Recalibration of mode constants (ASCs)
- Updated commercial traffic, especially the trip duration should be more realistic
- Added a run class for DRT scenarios
- Please note that the 6.3 version is released nearly at the same time
    - Because of that 6.2 was not calibrated to the same accuracy
    - Rather use the newest version, which also includes all features of 6.2

### 6.1.1 (2024-06-11)

- Fix ASCs in tbe 6.1 config
  - The calibrated ASCs have not been correctly copied to the 6.1 config, this is now fixed.
- All input files remain the same
  -  The existing output remains the same as well, because this run was using the correct ASC values

### 6.1 (2024-04-17)

- Trips from survey data are filtered slightly different
  - Previously, trips that did not have the flag `E_WEG_GUELTIG`, have been ignored.
  - However, this flag is not considered in SrV reports, or the Berlin website that reports the modal share.
  - To be more consistent with these reports, these trips are now considered as well.
  - This leads to slightly different mode shares compared to the previous version.

- Commercial traffic was updated to include recent changes
  - Temporal distribution was updated according to survey data
  - Separated car and freight/truck mode

### 6.0 (2024-02-20)

Initial release of the updated MATSim Open Berlin scenario. 
For more information, see the paper (tba.)
