
###################################
########### SETUP #################
###################################
JAR := matsim-berlin-*.jar
## The version this pipeline produces, named as the release candidate it builds. Its run config is generated
## from input/run-config-template.xml. Bumping this renames every artifact in $(OUTPUT).
VERSION := v7.3

## Sample size of the scenario to build, in percent. Override per invocation, e.g.
##   make prepare SAMPLE=10
## Supported are 1, 3, 10 and 25: the sample token goes into file names as <N>pct, and
## downsample-population rounds the fraction to whole percent, so fractions below 1 % would collide.
SAMPLE ?= 25
SAMPLE_SIZE_1 := 0.01
SAMPLE_SIZE_3 := 0.03
SAMPLE_SIZE_10 := 0.1
SAMPLE_SIZE_25 := 0.25
SAMPLE_SIZE := $(SAMPLE_SIZE_$(SAMPLE))
ifeq ($(SAMPLE_SIZE),)
$(error SAMPLE=$(SAMPLE) is not supported. Use one of: 1 3 10 25)
endif
## scales the simulated volumes up to full size before they are compared to the counts, i.e. 1 / SAMPLE_SIZE
COUNTS_SCALE_1 := 100
COUNTS_SCALE_3 := 33.333333
COUNTS_SCALE_10 := 10
COUNTS_SCALE_25 := 4
COUNTS_SCALE := $(COUNTS_SCALE_$(SAMPLE))
## the token that goes into the file names of the sample being built
SAMPLE_PCT := $(SAMPLE)pct

## The population, the freight and the cadyts plan selection are built once, at this sample size, and
## the smaller samples are downsampled from the result. Drawing the persons at the target size directly
## would be fine, but two of the steps are not:
##   - jsprit solves each carrier's share of the jobs, so at 1 % it serves the same stops with many
##     small tours: 46 % more tours, 35-48 % fewer stops each, a third less vehicle kilometres;
##   - the cadyts plan selection needs the mass of the full population to find a signal in the counts.
##     At 25 % it moves 8.9 % of the work activities between 2 km cells, spatially coherent; at 1 %
##     6.7 % against a 4.9 % random-reshuffle floor, with no coherence left.
## So every artifact below carries $(PIPELINE_PCT), except the final population and the calibration,
## which carry $(SAMPLE_PCT). Override it to build the whole chain small, e.g. for a local test:
##   make prepare SAMPLE=1 PIPELINE_SAMPLE=1
PIPELINE_SAMPLE ?= 25
PIPELINE_SIZE := $(SAMPLE_SIZE_$(PIPELINE_SAMPLE))
ifeq ($(PIPELINE_SIZE),)
$(error PIPELINE_SAMPLE=$(PIPELINE_SAMPLE) is not supported. Use one of: 1 3 10 25)
endif
ifneq ($(shell test $(SAMPLE) -le $(PIPELINE_SAMPLE) && echo ok),ok)
$(error SAMPLE=$(SAMPLE) is larger than PIPELINE_SAMPLE=$(PIPELINE_SAMPLE); the pipeline is only downsampled, never up)
endif
PIPELINE_PCT := $(PIPELINE_SAMPLE)pct
CRS := EPSG:25832
MAKE_XMX ?= 20G

## if you want to override these variables set them as environment-variables and run make -e
## make will then use the environment-variable instead what you defined here.
SVN_PATH := ../..
OUTPUT := output
## we use a tmp-dir because on the cluster the default-tmp-dir is to small
TMP_DIR := ./tmp
# Length of the simulation period as a multiple of 24h (1.125 = 27:00). Goes into the preprocessing and, as
# scenario.simulationPeriodInDays, into the configs made from the templates, since preprocessing and the scoring
# have to agree on where the day ends.
SIM_PERIOD_DAYS ?= 1.125
# Standard deviations of the person specific deviation from the mode constants, i.e. the random alternative specific
# constants of the estimated mixed logit model. The mean is the constant in the config, which the ASC calibration
# tunes. Walk is the reference mode, and the bus constant is fixed, so neither of them varies.
MODE_CONSTANT_SIGMAS ?= car=1.506777,bike=0.879757,pt=1.737971,ride=2.861008
# Multiplies the road capacity of the cadyts run on top of the sample size and the CAR_FACTOR copies of the car
# drivers, at 25 %: 0.25 x 5 x 3.2 = 4.0. The counts are still compared at 1 / (0.25 x 5). With the 1.5 that
# RunOpenBerlinCalibration defaults to, the run stays jammed through its 50 iterations (4.7 % of the agents stuck
# in the last one). At 3.2 it starts congested, with 10.7 % stuck, and nobody is stuck from iteration 16 on.
# Both measured with qsim. With dsim, 3.2 is uncongested from iteration 0 on (0 stuck). 1.5 starts as congested
# as qsim at 3.2 (10.0 % stuck), and nobody is stuck from iteration 10 on; at 1.0 the run is still jammed in
# iteration 50, at 2.0 it starts with half the congestion (5.4 % stuck).
CADYTS_SCALE_FACTOR ?= 1.5
# Heap (-Xmx and -Xms) of the cadyts run, per sample size. The cadyts run is built at PIPELINE_SAMPLE, so that
# selects the value. Only the 1 % value is backed by a measurement: 20G ran through 50 iterations (qsim), with
# 5-6G in use at the lows; the others are extrapolated from it. Override with CADYTS_XMX=...
CADYTS_XMX_1 := 10G
CADYTS_XMX_3 := 15G
CADYTS_XMX_10 := 60G
CADYTS_XMX_25 := 120G
CADYTS_XMX ?= $(CADYTS_XMX_$(PIPELINE_SAMPLE))
# The runs simulate with dsim (see the config templates), which needs this JVM option, see the README
DSIM_JVM_ARGS := --add-exports java.base/jdk.internal.misc=ALL-UNNAMED
# Scenario creation tool
JAVA_CP := java -Xmx$(MAKE_XMX) -XX:+UseParallelGC -Dorg.geotools.referencing.forceXY=true -Djava.io.tmpdir=$(TMP_DIR) -cp $(JAR)
JAVA_APP := $(JAVA_CP) org.matsim.prepare.RunOpenBerlinCalibration

## Python and SUMO both come from the virtual environment that `make python-env` builds from
## requirements.txt: the ASC calibration needs the calibration extra of the matsim python tools,
## and the network conversion needs netconvert. Override VENV to put the environment elsewhere,
## VENV_PYTHON to bootstrap it with a particular interpreter (the one on the cluster may be too
## old), or PYTHON / NETCONVERT to use an installation of your own. A native Windows venv puts
## its executables in Scripts/ rather than bin/: set VENV_BIN=$(VENV)/Scripts. The rest of this
## Makefile needs a POSIX shell in any case, so WSL or the cluster is the supported way to run it.
VENV ?= .venv
VENV_BIN ?= $(VENV)/bin
VENV_PYTHON ?= python3.12
PYTHON ?= $(VENV_BIN)/python
NETCONVERT ?= $(VENV_BIN)/netconvert
DVC ?= $(VENV_BIN)/dvc
ifeq ($(strip $(VENV)),)
$(error VENV must name a dedicated directory; its contents are wiped when the env is rebuilt)
endif
## MATSim iterations of one calibration run, and how many calibration runs to add to the study.
## Re-running the target continues the study instead of starting over.
ASC_CALIB_ITERATIONS ?= 500
ASC_CALIB_TRIALS ?= 10
ASC_CALIB_XMX ?= 60G
## Learning rate of the constants, and the largest change of a constant from one trial to the next.
ASC_CALIB_LR ?= 0.25
ASC_CALIB_MAX_STEP ?= 0.4
## Constants of the first trial, per sample. 1 %: the constants of the run with ride on the network (pce 0).
## 3 % and 10 %: v6.4's, which were calibrated per sample (3 %: berlin-v6.4-3pct.params.yaml, 10 %:
## berlin-v6.4.config.xml). Empty: calibrate.py's default.
ASC_CALIB_INITIAL_1 := car=0.3173973927176221,pt=-0.05868657427277152,bike=-1.1082142462864208,ride=-0.26412215176755466
ASC_CALIB_INITIAL_3 := car=-0.24687102068884909,pt=0.31212885153753606,bike=-0.9122497448793461,ride=-1.1981093625263186
ASC_CALIB_INITIAL_10 := car=-0.487593225702316,pt=0.43220302370275404,bike=-0.8720995248245994,ride=-1.153972863285258
ASC_CALIB_INITIAL ?= $(ASC_CALIB_INITIAL_$(SAMPLE))
## Optional yaml with the estimated (non-ASC) parameters of the choice model, used as the base of
## every trial. Empty means the parameters stay as they are in the generated config.
ASC_CALIB_BASE_PARAMS ?=

.PHONY: setup python-env import input-data prepare prepare-network-and-counts prepare-freight prepare-calibration prepare-run-cadyts prepare-initial prepare-asc-calibration analyze-freight
.DELETE_ON_ERROR:

###################################
######## INPUT ####################
###################################

GERMANY := $(SVN_PATH)/shared-svn/projects/matsim-germany
BERLINSHARED := $(SVN_PATH)/shared-svn/projects/matsim-berlin
BERLINPUBLIC := $(SVN_PATH)/public-svn/matsim/scenarios/countries/de/berlin

GERMAN_FREIGHT_25PCT := $(SVN_PATH)/public-svn/matsim/scenarios/countries/de/german-wide-freight/v2/german_freight.25pct.plans.xml.gz
GERMAN_FREIGHT_NETWORK := $(SVN_PATH)/public-svn/matsim/scenarios/countries/de/german-wide-freight/v2/germany-europe-network.xml.gz

AREA_POLY := input/v7.0/area/area.poly
AREA_SHP := input/v7.0/area/area.shp
PT_AREA := input/v7.0/pt-area/pt-area.shp
REMOVE_RAILWAY := input/remove-railway.xml
COUNTS_UNDERESTIMATED := input/counts_underestimated.csv
COUNTS_MAPPING := input/counts_mapping.csv
FACILITY_MAPPING := input/facility_mapping.json
COMMERCIAL_TRAFFIC_AREA_DATA := input/commercialTrafficAreaData.csv
FREIGHT_CONFIG := input/freight-config.xml
RUN_CONFIG_TEMPLATE := input/run-config-template.xml
ACTIVITY_MAPPING := input/activity_mapping.json


#SUMO_OSM_NETCONVERT_URL := https://raw.githubusercontent.com/eclipse-sumo/sumo/refs/tags/v1_20_0/data/typemap/osmNetconvert.typ.xml
SUMO_OSM_NETCONVERT := $(BERLINSHARED)/data/sumo/osmNetconvert.typ.xml
#SUMO_OSM_NETCONVERT_URBAN_DE_URL  := https://raw.githubusercontent.com/eclipse-sumo/sumo/refs/tags/v1_20_0/data/typemap/osmNetconvertUrbanDe.typ.xml
SUMO_OSM_NETCONVERT_URBAN_DE := $(BERLINSHARED)/data/sumo/osmNetconvertUrbanDe.typ.xml

#BRANDENBURG_OSM_URL := https://download.geofabrik.de/europe/germany/brandenburg-230101.osm.pbf 
BRANDENBURG_OSM_LOCAL := $(BERLINSHARED)/data/osm/brandenburg-230101.osm.pbf 

PLANUNGSRAUM_25833 := $(BERLINPUBLIC)/berlin-v7.0/input/shp/Planungsraum_EPSG_25833.shp
## link no longer working
#PLANUNGSRAUM_25833_URL := https://www.stadtentwicklung.berlin.de/planen/basisdaten_stadtentwicklung/lor/download/LOR_SHP_EPSG_25833.zip
REGION_4326 := $(BERLINPUBLIC)/berlin-v7.0/input/shp/region_4326.shp
BB_ZONES_4326 := $(BERLINPUBLIC)/berlin-v7.0/input/shp/berlinBrandenburg_Zones_VKZ_4326.shp
BB_BUILDINGS_4326 := $(BERLINPUBLIC)/berlin-v7.0/input/shp/buildings_BerlinBrandenburg_4326.shp
BERLIN_LANDUSE_4326 := $(BERLINPUBLIC)/berlin-v7.0/input/shp/berlinBrandenburg_landuse_4326.shp
BB_ZONES_VKZ_4326 := $(BERLINPUBLIC)/berlin-v7.0/input/shp/berlinBrandenburg_Zones_VKZ_4326.shp

COUNTS_BERLIN_2018 := $(BERLINSHARED)/berlin-v5.5/original_data/vmz_counts_2018/Datenexport_2018_TU_Berlin.xlsx
PLR_2013_2020 := $(BERLINSHARED)/data/statistik-berlin-brandenburg/PLR_2013_2020.csv
SRV_PERSONS := $(BERLINSHARED)/data/SrV/2018/converted/table-persons-income-class.csv
SRV_ACTS := $(BERLINSHARED)/data/SrV/2018/converted/table-activities.csv
BERLIN_COMMUTER := $(BERLINSHARED)/data/SrV/2018/converted/berlin-work-commuter.csv
SRV_ZONES := $(BERLINSHARED)/data/SrV/2018/zones/zones.shp

GTFS_DAY_TO_CONVERT := "2024-11-19"
GTFS_DATA := $(GERMANY)/gtfs/complete-pt-2024-10-27.zip 
VG5000_GEM := $(GERMANY)/vg5000/vg5000_ebenen_0101/VG5000_GEM.shp
REGIONALSTAT_POP := $(GERMANY)/regionalstatistik/population.csv
REGIONALSTAT_EMPL := $(GERMANY)/regionalstatistik/employed.json
REGIONALSTAT_COMMUTER := $(GERMANY)/regionalstatistik/commuter.csv
## (link no longer working; in general, mcloud no longer exists; RegioStar = spatial planning categories)
#REGIOSTAR_URL := https://mcloud.de/downloads/mcloud/536149D1-2902-4975-9F7D-253191C0AD07/RegioStaR-Referenzdateien.xlsx
REGIOSTAR := $(GERMANY)/RegioStaR-Referenzdateien.xlsx
VEHICLESFILE_IN := input/v7.3/berlin-v7.3-vehicleTypes.xml

###################################
######## OUTPUT ###################
###################################

FACILITIES_GPKG := $(OUTPUT)/facilities.gpkg

NETWORK_OSM := $(OUTPUT)/network.osm
## the two layers the network osm file is merged from. Scratch output of the $(NETWORK_OSM) rule, which
## deletes them again, so they live in the tmp dir rather than next to the artifacts.
NETWORK_OSM_DETAILED := $(TMP_DIR)/network-detailed.osm.pbf
NETWORK_OSM_COARSE := $(TMP_DIR)/network-coarse.osm.pbf
## the osm way types each layer keeps. The detailed layer is clipped to $(AREA_POLY) and also keeps the
## ways tagged bicycle=designated; the coarse layer is deliberately not clipped, so that traffic from
## outside the area still has a network to arrive on.
NETWORK_HIGHWAYS_DETAILED := motorway,motorway_link,trunk,trunk_link,primary,primary_link,secondary_link,secondary,tertiary,motorway_junction,residential,living_street,unclassified,cycleway
NETWORK_HIGHWAYS_COARSE := motorway,motorway_link,trunk,trunk_link,primary,primary_link,secondary_link,secondary,tertiary,motorway_junction
NETWORK_SUMO := $(OUTPUT)/sumo.net.xml
NETWORK_MATSIM := $(OUTPUT)/berlin-$(VERSION)-network.xml.gz
NETWORK_MATSIM_PT := $(OUTPUT)/berlin-$(VERSION)-network-with-pt.xml.gz

VMZ_COUNTS := $(OUTPUT)/berlin-$(VERSION)-counts-vmz.xml.gz
LINK_GEOMETRIES := $(OUTPUT)/berlin-$(VERSION)-network-linkGeometries.csv
FACILITIES_XML := $(OUTPUT)/berlin-$(VERSION)-facilities.xml.gz
BERLIN_ONLY := $(OUTPUT)/berlin-only-$(VERSION)-$(PIPELINE_PCT).plans.xml.gz
BRANDENBURG_ONLY := $(OUTPUT)/brandenburg-only-$(VERSION)-$(PIPELINE_PCT).plans.xml.gz
BERLIN_BRANDENBURG_STATIC := $(OUTPUT)/berlin-static-$(VERSION)-$(PIPELINE_PCT).plans.xml.gz
BERLIN_BRANDENBURG_ACTS := $(OUTPUT)/berlin-activities-$(VERSION)-$(PIPELINE_PCT).plans.xml.gz
BERLIN_BRANDENBURG_INITIAL := $(OUTPUT)/berlin-initial-$(VERSION)-$(PIPELINE_PCT).plans.xml.gz
BERLIN_CADYTS_INPUT := $(OUTPUT)/berlin-cadyts-input-$(VERSION)-$(PIPELINE_PCT).plans.xml.gz
## one cadyts run for the whole pipeline; the samples inherit its plan selection through the downsample
BERLIN_CADYTS_DIR := $(OUTPUT)/cadyts-$(PIPELINE_PCT)
BERLIN_CADYTS_CONFIG := $(OUTPUT)/cadyts-$(PIPELINE_PCT).config.xml
## .zst, not .gz: files inside a run directory are written with controller.compressionType, which
## defaults to zst since matsim 2026. Only files whose name we pass in ourselves end in .gz.
BERLIN_CADYTS_OUTPUT := $(BERLIN_CADYTS_DIR)/cadyts.output_plans.xml.zst
BERLIN_CADYTS_FINAL := $(OUTPUT)/berlin-$(VERSION)-$(PIPELINE_PCT).plans_cadyts.xml.gz
BERLIN_BRANDENBURG_INITIAL_AFTER_CADYTS := $(OUTPUT)/berlin-$(VERSION)-$(PIPELINE_PCT).plans-initial.xml.gz
## the run input of the sample being built: the file above for SAMPLE=25, a downsample of it otherwise
BERLIN_PLANS_INITIAL := $(OUTPUT)/berlin-$(VERSION)-$(SAMPLE_PCT).plans-initial.xml.gz
## one ASC calibration study per sample, so the run ensembles of the samples can coexist
BERLIN_ASC_CALIB_DIR := $(OUTPUT)/asc-calib-$(SAMPLE_PCT)
BERLIN_ASC_CALIB_CONFIG := $(OUTPUT)/asc-calib-$(SAMPLE_PCT).config.xml
BERLIN_ASC_CALIB_PARAMS := $(OUTPUT)/berlin-$(VERSION)-$(SAMPLE_PCT).mode-params-calibrated.yaml
## the output population of the best calibration trial, the population of the run config (as in v7.1)
BERLIN_ASC_CALIB_PLANS := $(OUTPUT)/berlin-$(VERSION)-$(SAMPLE_PCT).plans-calibrated.xml.gz
## the run config of this version: the calibration config with the calibrated mode constants
BERLIN_RUN_CONFIG := $(OUTPUT)/berlin-$(VERSION)-$(SAMPLE_PCT).config.xml
COMMERCIAL_FACILITIES := $(OUTPUT)/commercialFacilities.xml.gz
BERLIN_SMALLSCALE_COMMERCIAL := $(OUTPUT)/berlin-small-scale-commercialTraffic-$(VERSION)-$(PIPELINE_PCT).plans.xml.gz
## the commercial traffic v7.0 generated, which v7.1 used and the cadyts input is built from, see its rule
BERLIN_SMALLSCALE_COMMERCIAL_V70 := $(BERLINPUBLIC)/berlin-v7.0/input/berlin-small-scale-commercialTraffic-v7.0-25pct.plans.xml.gz
BERLIN_SMALLSCALE_COMMERCIAL_FROZEN := $(OUTPUT)/berlin-small-scale-commercialTraffic-v7.0-$(PIPELINE_PCT).plans.xml.gz
## jsprit scratch output and its analysis, for the one commercial traffic generation
COMMERCIAL_TRAFFIC_OUT := $(OUTPUT)/commercialPersonTraffic-$(PIPELINE_PCT)
FREIGHT_ANALYSIS_OUT := $(OUTPUT)/analysis-freight-$(PIPELINE_PCT)
FREIGHT_OD_REPORT := $(FREIGHT_ANALYSIS_OUT)/commercial_od_summary.csv
FREIGHT_TOUR_REPORT := $(FREIGHT_ANALYSIS_OUT)/commercial_tour_kpi.csv

BERLIN_BRANDENBURG_LONGHAULFREIGHT := $(OUTPUT)/berlin-longHaulFreight-$(VERSION)-$(PIPELINE_PCT).plans.xml.gz

## this is produced together with BERLIN_CADYTS_FINAL, it has an own target now
BERLIN_CADYTS_SELECTION := $(OUTPUT)/berlin-$(VERSION)-$(PIPELINE_PCT).plans_selection_cadyts.csv
## its produced together with the commercial-facilities and has an own target now
DATA_DISTR_PER_ZONE := $(OUTPUT)/dataDistributionPerZone.csv

VEHICLESFILE_OUT := $(OUTPUT)/berlin-$(VERSION)-vehicleTypes.xml

## per link features of the sumo network: written by network-from-sumo next to the network and read by
## apply-network-params two steps later in the same recipe, so it never leaves the $(NETWORK_MATSIM) rule
NETWORK_FT := $(OUTPUT)/berlin-$(VERSION)-network-ft.csv.gz


###################################
######## OUTPUT ###################
###################################

$(JAR):
	./mvnw clean package -DskipTests=true

# Preprocessing and cleaning of raw osm data to geo-referenced activity facilities.
$(FACILITIES_GPKG): $(BRANDENBURG_OSM_LOCAL) $(ACTIVITY_MAPPING) | setup
	$(JAVA_APP) prepare facility-shp\
	 --activity-mapping $(word 2,$^)\
	 --input $<\
	 --output $@

# filtering for those parts of the osm data that we need for the network: three osmosis stages, run
# from the osmosis libraries in the pom rather than from an installation on the PATH.
$(NETWORK_OSM): $(BRANDENBURG_OSM_LOCAL) $(AREA_POLY) $(REMOVE_RAILWAY) | setup

	# Detailed network includes bikes as well, and only reaches as far as the area
	$(JAVA_APP) prepare filter-osm-ways $<\
	 --highways $(NETWORK_HIGHWAYS_DETAILED)\
	 --bicycle designated\
	 --area $(word 2,$^)\
	 --output $(NETWORK_OSM_DETAILED)

	# Coarse network of the major roads, kept beyond the area as well
	$(JAVA_APP) prepare filter-osm-ways $<\
	 --highways $(NETWORK_HIGHWAYS_COARSE)\
	 --output $(NETWORK_OSM_COARSE)

	# Merge the two layers and drop the railway tags
	$(JAVA_APP) prepare merge-osm $(NETWORK_OSM_COARSE) $(NETWORK_OSM_DETAILED)\
	 --tag-transform $(word 3,$^)\
	 --output $@

	rm $(NETWORK_OSM_DETAILED) $(NETWORK_OSM_COARSE)

# converting the network from OSM format to SUMO format:
$(NETWORK_SUMO): $(NETWORK_OSM) $(SUMO_OSM_NETCONVERT) $(SUMO_OSM_NETCONVERT_URBAN_DE) | setup
	command -v $(NETCONVERT) >/dev/null || { echo "$(NETCONVERT) not found; run: make python-env"; exit 1; }
	$(NETCONVERT) --geometry.remove --ramps.guess --ramps.no-split\
	 --type-files $(SUMO_OSM_NETCONVERT),$(SUMO_OSM_NETCONVERT_URBAN_DE)\
	 --tls.guess-signals true --tls.discard-simple --tls.join --tls.default-type actuated\
	 --junctions.join --junctions.corner-detail 5\
	 --roundabouts.guess --remove-edges.isolated\
	 --no-internal-links --keep-edges.by-vclass passenger,truck,bicycle\
	 --remove-edges.by-vclass hov,tram,rail,rail_urban,rail_fast,pedestrian\
	 --output.original-names --output.street-names\
	 --osm.lane-access false --osm.bike-access false\
	 --osm.all-attributes\
	 --osm.extra-attributes smoothness,surface,crossing,tunnel,traffic_sign,bus:lanes,bus:lanes:forward,bus:lanes:backward,cycleway,cycleway:right,cycleway:left,bicycle\
	 --proj "+proj=utm +zone=32 +ellps=GRS80 +towgs84=0,0,0,0,0,0,0 +units=m +no_defs"\
	 --ignore-errors --ignore-errors.connections\
	 --osm-files $< -o=$@


# converting the network from SUMO format to MATSim format:
$(NETWORK_MATSIM): $(NETWORK_SUMO) | setup
	$(JAVA_APP) prepare network-from-sumo $< --target-crs $(CRS) --lane-restrictions REDUCE_CAR_LANES --output $@

	$(JAVA_APP) prepare clean-network $@ --output $@ --modes car,bike,ride,truck --remove-turn-restrictions

	$(JAVA_APP) prepare reproject-network\
	 --input $@	--output $@\
	 --input-crs $(CRS) --target-crs $(CRS)\
	 --mode 'truck=truck8t;truck18t;truck40t'

	$(JAVA_APP) prepare apply-network-params freespeed capacity\
	  --network $@ --output $@\
	  --input-features $(NETWORK_FT)\
	  --model org.matsim.prepare.network.BerlinNetworkParams

	$(JAVA_APP) prepare apply-network-params capacity\
	  --network $@ --output $@\
	  --input-features $(NETWORK_FT)\
	  --road-types residential,living_street\
	  --capacity-bounds 0.3\
	  --model org.matsim.application.prepare.network.params.hbs.HBSNetworkParams\
	  --decrease-only

# Written by network-from-sumo, the first step of the recipe above, next to the network (like
# $(NETWORK_FT), but this one is read by another rule). Same as $(DATA_DISTR_PER_ZONE): give it the
# timestamp of the network so it does not count as out of date.
$(LINK_GEOMETRIES): $(NETWORK_MATSIM) | setup
	test -f $@ || { echo "$@ is missing; delete $< to have both written again"; exit 1; }
	touch -r $< $@

# add the PT network. Generates MATSim transit schedule as a side effect.  Note that this uses "complete-pt-2024-10-27.zip" as hardcoded input.
$(NETWORK_MATSIM_PT): $(NETWORK_MATSIM) $(GTFS_DATA) $(PT_AREA) $(VMZ_COUNTS) $(COUNTS_UNDERESTIMATED) | setup
	$(JAVA_APP) prepare transit-from-gtfs --network $< --output=$(OUTPUT)\
	 --name berlin-$(VERSION) --date $(GTFS_DAY_TO_CONVERT) --target-crs $(CRS) \
	 $(word 2,$^)\
	 --copy-late-early\
	 --transform-stops org.matsim.prepare.pt.CorrectStopLocations\
	 --transform-routes org.matsim.prepare.pt.CorrectRouteTypes\
	 --transform-schedule org.matsim.application.prepare.pt.AdjustSameDepartureTimes\
	 --pseudo-network withLoopLinks\
	 --merge-stops mergeToParentAndRouteTypes\
	 --shp $(word 3,$^)

	$(JAVA_APP) prepare endless-circle-line\
	  --network $(NETWORK_MATSIM_PT)\
	  --transit-schedule $(OUTPUT)/berlin-$(VERSION)-transitSchedule.xml.gz\
	  --transit-vehicles $(OUTPUT)/berlin-$(VERSION)-transitVehicles.xml.gz\
	  --output-transit-schedule $(OUTPUT)/berlin-$(VERSION)-transitSchedule.xml.gz\
	  --output-transit-vehicles $(OUTPUT)/berlin-$(VERSION)-transitVehicles.xml.gz

  # Very last step depends on counts and the network to set better capacities
	$(JAVA_APP) prepare link-capacity-from-measurements\
	 	--network $@\
	 	--counts $(word 4,$^)\
	 	--under-estimated $(word 5,$^)\
	 	--output $@

# register the VMZ counts (from 2018; see filename below) onto the network:
$(VMZ_COUNTS): $(NETWORK_MATSIM) $(COUNTS_BERLIN_2018) $(LINK_GEOMETRIES) $(COUNTS_MAPPING) | setup
	$(JAVA_APP) prepare counts-from-vmz\
	 --network $<\
	 --excel $(word 2,$^)\
	 --network-geometries $(word 3,$^)\
	 --output $@\
	 --input-crs EPSG:31468\
	 --target-crs $(CRS)\
	 --counts-mapping $(word 4, $^)

# convert the gpkg facilities (for activity locations) into MATSim format.
$(FACILITIES_XML): $(NETWORK_MATSIM) $(FACILITIES_GPKG) $(FACILITY_MAPPING) $(PLANUNGSRAUM_25833) | setup
	$(JAVA_APP) prepare facilities --network $< --shp $(word 2,$^)\
	 --facility-mapping $(word 3,$^)\
	 --zones-shp $(word 4,$^)\
	 --output $@

#TODO: create veh types xml file in code; incl. commercial types from RE and longDistanceFreight types from CL

# (presumably generates a synthetic population for Berlin from the "PLR" data, i.e. the population attribute marginals at LOR500 level)
$(BERLIN_ONLY): $(PLR_2013_2020) $(PLANUNGSRAUM_25833) $(FACILITIES_GPKG) | setup
	$(JAVA_APP) prepare berlin-population\
		--input $<\
		--sample $(PIPELINE_SIZE)\
		--shp $(word 2,$^) --shp-crs EPSG:25833\
		--facilities $(word 3,$^) --facilities-attr resident\
		--output $@

$(BRANDENBURG_ONLY): $(FACILITIES_GPKG) $(VG5000_GEM) $(REGIONALSTAT_POP) $(REGIONALSTAT_EMPL) | setup
	$(JAVA_APP) prepare brandenburg-population\
	 --sample $(PIPELINE_SIZE)\
	 --shp $(word 2,$^)\
	 --population $(word 3,$^)\
	 --employees $(word 4,$^)\
	 --facilities $< --facilities-attr resident\
	 --output $@

# (merges the two population, and joins spatial category into each person)
$(BERLIN_BRANDENBURG_STATIC): $(BERLIN_ONLY) $(BRANDENBURG_ONLY) $(REGIOSTAR) | setup
	$(JAVA_APP) prepare merge-populations $< $(word 2, $^)\
	 --output $@

	$(JAVA_APP) prepare lookup-regiostar --input $@ --output $@ --xls $(word 3, $^)

$(BERLIN_BRANDENBURG_ACTS): $(BERLIN_BRANDENBURG_STATIC) $(SRV_PERSONS) $(SRV_ACTS) $(SRV_ZONES) $(FACILITIES_XML) $(NETWORK_MATSIM) | setup
	$(JAVA_APP) prepare activity-sampling --seed 1 --input $< --output $@ --persons $(word 2, $^) --activities $(SRV_ACTS)

	$(JAVA_APP) prepare assign-reference-population --population $@ --output $@\
	 --persons $(word 2, $^)\
	 --activities $(word 3, $^)\
	 --shp $(word 4,$^)\
	 --shp-crs $(CRS)\
	 --facilities $(word 5,$^)\
	 --network $(word 6,$^)\

# ("reference population" = population taken from SrV; used to assign activity chains. SrV records have to be processed (manually, not automatically done here) by extract_population_data.py to create src/main/python/table-....csv as input.
# Input tables can also be found on shared-svn (restricted access): https://svn.vsp.tu-berlin.de/repos/shared-svn/projects/matsim-berlin/data/SrV/converted/
# Assign activity locations to agents (except home, which is set before).
# This computes work-locations based on REGIONALSTAT_COMMUTER & BERLIN_COMMUTER, edu- and secondary-locations are selected based on a distance from the last location, next location is ignored
$(BERLIN_BRANDENBURG_INITIAL): $(BERLIN_BRANDENBURG_ACTS) $(FACILITIES_XML) $(NETWORK_MATSIM) $(VG5000_GEM) $(REGIONALSTAT_COMMUTER) $(BERLIN_COMMUTER) | setup
# --sample: the commuter matrix is consumed as a quota, each assigned person uses up 1/sample commuters
	$(JAVA_APP) prepare init-location-choice\
	 --input $<\
	 --output $@\
	 --sample $(PIPELINE_SIZE)\
	 --facilities $(word 2,$^)\
	 --network $(word 3,$^)\
	 --shp $(word 4,$^)\
	 --commuter $(word 5,$^)\
	 --berlin-commuter $(word 6,$^)

## Small-scale commercial
$(COMMERCIAL_FACILITIES): $(REGION_4326) $(BB_ZONES_4326) $(BB_BUILDINGS_4326) $(BERLIN_LANDUSE_4326) $(COMMERCIAL_TRAFFIC_AREA_DATA) | setup
# The contrib opens the per-zone file for appending (LanduseBuildingAnalysis.writeCSVWithCategoryHeader,
# IOUtils.getBufferedWriter(..., append = true)), so a rerun puts a second copy, header included, behind
# the first, and generate-small-scale-commercial-traffic then dies on NumberFormatException "Inhabitants".
	rm -f $(DATA_DISTR_PER_ZONE)
	$(JAVA_APP) prepare create-data-distribution-of-structure-data\
	 --outputFacilityFile $@\
	 --outputDataDistributionFile $(DATA_DISTR_PER_ZONE)\
	 --landuseConfiguration useOSMBuildingsAndLanduse\
	 --regionsShapeFileName $<\
	 --regionsShapeRegionColumn "GEN"\
	 --zoneShapeFileName $(word 2,$^)\
	 --zoneShapeFileNameColumn "id"\
	 --buildingsShapeFileName $(word 3,$^)\
	 --shapeFileBuildingTypeColumn "type"\
	 --landuseShapeFileName $(word 4,$^)\
	 --shapeFileLanduseTypeColumn "fclass"\
	 --shapeCRS "EPSG:4326"\
	 --pathToInvestigationAreaData $(word 5,$^)

# This file is written by the recipe above, and written before the file that recipe is named after,
# so it is always older than its own prerequisite. Give it the timestamp of the file it was written
# with, otherwise it is out of date on every invocation and drags the whole commercial traffic chain
# (jsprit!) and everything downstream of it along.
$(DATA_DISTR_PER_ZONE): $(COMMERCIAL_FACILITIES) | setup
	test -f $@ || { echo "$@ is missing; delete $< to have both written again"; exit 1; }
	touch -r $< $@

# The resistance factors of the gravity model are the single --resistanceFactor that v7.1 used implicitly: the
# contrib's default of 0.005 until it was split per segment without a default. 0.2 / 0.1, the values of other
# deployments, make the commercial trips a third (business, service) to a half (goods) as long and halve the
# vehicle kilometres; that is a change of the scenario to make on purpose, not along the way. The resistance is
# exp(-factor * monetary travel cost) of an example van, whose cost per second the contrib has since halved, so
# 0.005 now decays a little less with distance than it did in v7.1.
# One plan per tour, the one jsprit solved. With more plan variants per agent the contrib adds copies of the tour
# with the stops in random order (CreateDifferentPlansForFreightPopulation) for cadyts to choose from. They are not
# alternatives of the demand but worse routes of the same tour, 20-27 % longer, and at 25 % cadyts chose among them
# almost at random, adding 13-26 % to the commercial vehicle kilometres.
# The network and the output directory go in as config settings: matsim-libs #5103 removed --network and --pathOutput,
# and since then unknown options are passed on as config arguments, of which only the --config: ones are applied.
# The old options would be dropped silently and the run would stop for want of a network.
$(BERLIN_SMALLSCALE_COMMERCIAL): $(NETWORK_MATSIM) $(COMMERCIAL_FACILITIES) $(DATA_DISTR_PER_ZONE) $(BB_ZONES_VKZ_4326) $(FREIGHT_CONFIG) | setup
	$(JAVA_APP) prepare generate-small-scale-commercial-traffic\
	  $(word 5,$^)\
	 --pathToZoneAttributes $(abspath $(word 3,$^))\
	 --pathToCommercialFacilities $(abspath $(word 2,$^))\
	 --sample $(PIPELINE_SIZE)\
	 --jspritIterations 10\
	 --creationOption createNewCarrierFile\
	 --config:network.inputNetworkFile=$(abspath $<)\
	 --smallScaleCommercialTrafficType completeSmallScaleCommercialTraffic\
	 --zoneShapeFileName $(abspath $(word 4,$^))\
	 --zoneShapeFileNameColumn "id"\
	 --shapeCRS "EPSG:4326"\
	 --resistanceFactor_commercialPersonTraffic 0.005\
	 --resistanceFactor_goodsTraffic 0.005\
	 --numberOfPlanVariantsPerAgent 1\
	 --nameOutputPopulation $(notdir $@)\
	 --config:controller.outputDirectory=$(abspath $(COMMERCIAL_TRAFFIC_OUT))

	mv $(COMMERCIAL_TRAFFIC_OUT)/$(notdir $@) $@

# jsprit routes on the unfiltered network and enforces the vehicle's network mode only through a
# toll (CarriersUtils.addRoadPricingForVRPToEnsureSolutionsBasedOnNetworkModes, 1000 per link), so
# a leg takes a bike-only link whenever the legal detour is dearer. Since matsim-libs #5024 those
# routes are copied verbatim into the population, and the qsim rejects them at the start of the
# cadyts run. Drop the routes and let MATSim route them itself on the mode-filtered network.
	$(JAVA_APP) prepare clean-population\
	 --plans $@\
	 --remove-routes\
	 --output $@
	#rm -r $(COMMERCIAL_TRAFFIC_OUT) delete or keep?

# The cadyts input takes the commercial traffic v7.0 generated, as v7.1 did, not the one generated above, until that
# one is understood (#217): its fleet sizing and repair loop come from a later contrib and give more tours with fewer
# stops and a fifth more vehicle kilometres. The rule above stays for that work (make analyze-freight). The file has
# activities by coordinate only, so it fits this network. v7.0 gave most tours five plans for cadyts to choose from:
# the one jsprit solved, which is selected, and copies with the stops in random order. Only the selected one is kept,
# for the reason given at the rule above.
$(BERLIN_SMALLSCALE_COMMERCIAL_FROZEN): $(BERLIN_SMALLSCALE_COMMERCIAL_V70) | setup
	$(JAVA_APP) prepare clean-population\
	 --plans $<\
	 --remove-unselected-plans\
	 --output $@
# v7.0 had one truck mode and named the weight class as the vehicle type. Here the vehicle types are named like the
# weight-specific modes, so the truck tours get their mode from the type they name, and name it under its new name.
	$(JAVA_APP) prepare leg-mode-from-vehicle-type $@\
	 --type light8t=truck8t,medium18t=truck18t,heavy40t=truck40t\
	 --output $@
ifneq ($(PIPELINE_SIZE),0.25)
# As for $(BERLIN_BRANDENBURG_LONGHAULFREIGHT): the file is a 25 % sample, the name of the target does not say 25pct.
	$(JAVA_APP) prepare downsample-population $@\
	 --sample-size 0.25\
	 --samples $(PIPELINE_SIZE)
	mv $(@:.xml.gz=-$(PIPELINE_PCT).xml.gz) $@
endif

$(BERLIN_CADYTS_INPUT): $(BERLIN_BRANDENBURG_INITIAL) $(BERLIN_SMALLSCALE_COMMERCIAL_FROZEN) | setup
	$(JAVA_APP) prepare merge-populations $^\
	 --output $@

$(VEHICLESFILE_OUT): $(VEHICLESFILE_IN) | setup
	cp $(VEHICLESFILE_IN) $(VEHICLESFILE_OUT)

$(BERLIN_CADYTS_OUTPUT): $(BERLIN_CADYTS_INPUT) $(NETWORK_MATSIM_PT) $(VEHICLESFILE_OUT) | setup
	cat input/cadyts-config-template.xml | sed -e "s/==VERSION==/$(VERSION)/g" -e "s/==SAMPLE==/$(PIPELINE_PCT)/g"\
	 -e "s/==SIM_PERIOD_DAYS==/$(SIM_PERIOD_DAYS)/g" > $(BERLIN_CADYTS_CONFIG)
	CADYTS_XMX=$(CADYTS_XMX) ./src/main/sh/cadyts.sh $(BERLIN_CADYTS_CONFIG) $(VERSION) $(PIPELINE_PCT) $(CADYTS_SCALE_FACTOR)

$(BERLIN_CADYTS_FINAL): $(BERLIN_CADYTS_OUTPUT) $(BERLIN_CADYTS_INPUT) | setup
	$(JAVA_APP) prepare extract-plans-idx\
	 --input $<\
	 --output $(BERLIN_CADYTS_SELECTION)

	$(JAVA_APP) prepare select-plans-idx\
	 --input $(word 2,$^)\
	 --csv $(BERLIN_CADYTS_SELECTION)\
	 --output $@
 
# Same as for $(DATA_DISTR_PER_ZONE): written by the recipe above, by the step before the one that
# writes $(BERLIN_CADYTS_FINAL), so it needs the timestamp of that file to not count as out of date.
$(BERLIN_CADYTS_SELECTION): $(BERLIN_CADYTS_FINAL) | setup
	test -f $@ || { echo "$@ is missing; delete $< to have both written again"; exit 1; }
	touch -r $< $@

# The German wide freight population is a 25 % sample, so the extract is one too, which is what the
# pipeline is built at. It is merged into the population below and downsampled together with it.
# Long-haul freight uses the 40 t mode; the tool's default became car with matsim-libs #4708.
$(BERLIN_BRANDENBURG_LONGHAULFREIGHT): $(GERMAN_FREIGHT_25PCT) $(GERMAN_FREIGHT_NETWORK) $(AREA_SHP) | setup
	$(JAVA_APP) prepare extract-freight-trips $<\
	 --network $(word 2,$^)\
	 --input-crs $(CRS)\
	 --target-crs $(CRS)\
	 --shp $(word 3,$^)\
	 --cut-on-boundary\
	 --legMode truck40t\
	 --subpopulation longDistanceFreight\
	 --output $@
ifneq ($(PIPELINE_SIZE),0.25)
# Only when the pipeline itself is built smaller: the name of the extract does not say 25pct, so
# downsample-population appends its own token instead of replacing one, and the sample has to be moved
# onto the target. See the rule for $(BERLIN_PLANS_INITIAL) for the other, the regular case.
	$(JAVA_APP) prepare downsample-population $@\
	 --sample-size 0.25\
	 --samples $(PIPELINE_SIZE)
	mv $(@:.xml.gz=-$(PIPELINE_PCT).xml.gz) $@
endif

# These depend on the output of cadyts calibration runs
# should we really use NETWORK_MATSIM here or not maybe NETWORK_MATSIM_PT
$(BERLIN_BRANDENBURG_INITIAL_AFTER_CADYTS): $(FACILITIES_XML) $(NETWORK_MATSIM) $(BERLIN_BRANDENBURG_LONGHAULFREIGHT) $(BERLIN_CADYTS_FINAL) $(AREA_SHP) | setup
	$(JAVA_APP) prepare scenario-cutout\
	 --population $(word 4,$^)\
	 --facilities $<\
	 --network $(word 2,$^)\
	 --output-population $@\
	 --output-network $(OUTPUT)/network-cutout-$(PIPELINE_PCT).xml.gz\
	 --output-facilities $(OUTPUT)/facilities-cutout-$(PIPELINE_PCT).xml.gz\
	 --input-crs $(CRS)\
	 --shp $(word 5,$^)

# Give each activity its own typical duration, kept in the person's typicalDurations attribute, which the scoring
# reads (scoring.typicalDurationSource = personAttribute), instead of encoding the typical duration in the activity type.
# clean redundant max-duration attributes and reschedule plans whose activities run past the simulation day,
# order-preserving, so the last activity keeps a positive window.
	$(JAVA_APP) prepare reschedule-late-plans $@ --output $@ --simulation-period-in-days $(SIM_PERIOD_DAYS)
# switch off wrap-around scoring: split first and last act of the day into separate _morning and _evening act types.
	$(JAVA_APP) prepare split-wrap-around-activities $@ --output $@
# encode each activity's typical duration in the person attribute. Must run after the wrap-around split, so the (now
# differing) morning/evening types take the non-wrap-around branch.
	$(JAVA_APP) prepare encode-typical-duration $@ --output $@ --simulation-period-in-days $(SIM_PERIOD_DAYS) --min-typical-duration 300
# for short activities, remove the end time and encode the span as a maximum duration instead.
	$(JAVA_APP) prepare end-time-to-duration $@ --output $@ --end-time-to-duration 1800

	$(JAVA_APP) prepare set-car-avail --input $@ --output $@

	$(JAVA_APP) prepare check-car-avail --input $@ --output $@ --mode walk

	$(JAVA_APP) prepare fix-subtour-modes --input $@ --output $@ --coord-dist 100

# draw each person's deviation from the mode constants once, here, so that the population carries the taste
# distribution and every run that reads it scores the same person the same way. Before the freight merge, because
# only the person subpopulation is scored with taste variations.
	$(JAVA_APP) prepare draw-mode-constant-variations $@ --output $@\
	 --seed 1\
	 --sigma $(MODE_CONSTANT_SIGMAS)

	$(JAVA_APP) prepare merge-populations $@ $(word 3,$^)\
		--output $@

# The run input of the sample being built. Everything above is built once at $(PIPELINE_SIZE), so for a
# smaller sample the persons, the commercial and long-haul freight agents and the plans that cadyts
# selected are all downsampled together, here at the end. downsample-population writes its output next
# to its input with the sample token in the name replaced, which is exactly this rule's target.
ifneq ($(SAMPLE_PCT),$(PIPELINE_PCT))
$(BERLIN_PLANS_INITIAL): $(BERLIN_BRANDENBURG_INITIAL_AFTER_CADYTS) | setup
	$(JAVA_APP) prepare downsample-population $<\
	 --sample-size $(PIPELINE_SIZE)\
	 --samples $(SAMPLE_SIZE)
endif

# The run config of this version, before calibration. It goes next to the artifacts it refers to,
# because the relative paths in it are resolved against the directory of the config file. Everything
# that depends on the sample size is substituted in here, the calibration itself is sample agnostic.
$(BERLIN_ASC_CALIB_CONFIG): $(RUN_CONFIG_TEMPLATE) | setup
	sed -e "s/==VERSION==/$(VERSION)/g"\
	 -e "s/==SAMPLE==/$(SAMPLE_PCT)/g"\
	 -e "s/==SAMPLE_SIZE==/$(SAMPLE_SIZE)/g"\
	 -e "s/==COUNTS_SCALE==/$(COUNTS_SCALE)/g"\
	 -e "s/==SIM_PERIOD_DAYS==/$(SIM_PERIOD_DAYS)/g"\
	 -e "s|==AREA_SHP==|$(abspath $(AREA_SHP))|g"\
	 $< > $@

# Calibrate the mode constants against the SrV mode shares. Each trial is a full scenario run, so
# this is by far the most expensive step; ASC_CALIB_TRIALS runs are added per invocation, and
# re-running continues the study in $(BERLIN_ASC_CALIB_DIR) instead of starting over.
# The calibration runs differ from a scenario run only in the settings passed here: the calibration
# finds the mode shares of a run by globbing for output_trips.csv.gz and output_persons.csv.gz, so
# the output has to be gzipped, not zstd; and it only reads the mode shares, so the expensive noise
# and emission dashboards are skipped.
$(BERLIN_ASC_CALIB_PARAMS): $(BERLIN_ASC_CALIB_CONFIG) $(BERLIN_PLANS_INITIAL) $(NETWORK_MATSIM_PT) $(FACILITIES_XML) $(VMZ_COUNTS) $(VEHICLESFILE_OUT) | setup
	command -v $(PYTHON) >/dev/null || { echo "$(PYTHON) not found; run: make python-env"; exit 1; }
	$(PYTHON) src/main/python/calibrate.py\
	 --jar '$(JAR)'\
	 --config $<\
	 --run-dir $(BERLIN_ASC_CALIB_DIR)\
	 --output $@\
	 --output-plans $(BERLIN_ASC_CALIB_PLANS)\
	 --trials $(ASC_CALIB_TRIALS)\
	 --lr $(ASC_CALIB_LR)\
	 --max-step $(ASC_CALIB_MAX_STEP)\
	 $(if $(ASC_CALIB_INITIAL),--initial $(ASC_CALIB_INITIAL))\
	 --jvm-args "-Xmx$(ASC_CALIB_XMX) -Xms$(ASC_CALIB_XMX) -XX:+AlwaysPreTouch -XX:+UseParallelGC $(DSIM_JVM_ARGS)"\
	 --args "--iterations $(ASC_CALIB_ITERATIONS)\
	 --config:controller.overwriteFiles=deleteDirectoryIfExists\
	 --config:controller.compressionType=gzip\
	 --config:simwrapper.exclude=NoiseDashboard,EmissionsDashboard"\
	 $(if $(ASC_CALIB_BASE_PARAMS),--base-params $(abspath $(ASC_CALIB_BASE_PARAMS)))

# Written by the recipe above, next to the parameters of the same trial; see $(BERLIN_CADYTS_SELECTION). For
# a study that finished before the recipe wrote it, delete $< and re-run with ASC_CALIB_TRIALS=0: that writes
# both from the trials already in the study, without running new ones.
$(BERLIN_ASC_CALIB_PLANS): $(BERLIN_ASC_CALIB_PARAMS) | setup
	test -f $@ || { echo "$@ is missing; delete $< and re-run with ASC_CALIB_TRIALS=0 to have both written from the existing study"; exit 1; }
	touch -r $< $@

# Bake the calibrated mode constants into the config: this is the run config of this version. Its
# population is the output population of the trial the constants come from, the end of the chain of
# calibration runs, not the initial plans the calibration started from. It still points at the
# artifacts in $(OUTPUT); to publish it, upload those and point it at them.
$(BERLIN_RUN_CONFIG): $(BERLIN_ASC_CALIB_CONFIG) $(BERLIN_ASC_CALIB_PARAMS) $(BERLIN_ASC_CALIB_PLANS) | setup
	$(JAVA_APP) prepare write-run-config\
	 --config $<\
	 --yaml $(word 2,$^)\
	 --plans ./$(notdir $(word 3,$^))\
	 --run-id berlin-$(VERSION)-$(SAMPLE_PCT)\
	 --output $@

setup:
	echo "setup directories (pipeline at $(PIPELINE_SIZE), scenario SAMPLE=$(SAMPLE) -> $(SAMPLE_SIZE), tagged $(SAMPLE_PCT))"
	mkdir -p $(OUTPUT)
	mkdir -p $(TMP_DIR)

# The environment the pipeline's python and netconvert come from. Not a prerequisite of anything:
# the rules that need it check for it and point here, so that rebuilding the environment does not
# invalidate the expensive artifacts that were built with it.
# --clear because `python -m venv` on an existing directory neither errors nor cleans, so without
# it a requirement dropped from requirements.txt would never be uninstalled, and a run that failed
# half way through would be installed on top of rather than repaired. pip runs as `python -m pip`
# because driving pip through bin/pip makes it replace itself while running, and because bin/pip's
# #! line breaks once the path to it passes 127 characters, which cluster home directories do.
$(VENV)/.stamp: requirements.txt
	$(VENV_PYTHON) -m venv --clear $(VENV)
	$(VENV_BIN)/python -m pip install --upgrade pip
	$(VENV_BIN)/python -m pip install -r requirements.txt
	touch $@

python-env: $(VENV)/.stamp
	echo "python env in $(VENV), built with $(VENV_PYTHON)"

# Pin a file from one of the SVN remotes as a DVC import, e.g.
#   make import FILE=shared-svn/projects/matsim-germany/regionalstatistik/commuter.csv
# The first path component names the DVC remote, the rest is the path on it. The pointer file
# lands at the same path under input/, next to the existing imports.
IMPORT_REMOTE = $(firstword $(subst /, ,$(FILE)))
IMPORT_PATH = $(patsubst $(IMPORT_REMOTE)/%,%,$(FILE))
IMPORT_DEST = input/$(FILE)

import:
	@test -n "$(FILE)" -a "$(IMPORT_PATH)" != "$(FILE)" || { echo "usage: make import FILE=<dvc-remote>/<path-on-remote>" >&2; exit 1; }
	@command -v $(DVC) >/dev/null || { echo "$(DVC) not found; run: make python-env" >&2; exit 1; }
	@$(DVC) remote list | awk '{print $$1}' | grep -qx "$(IMPORT_REMOTE)" || { echo "unknown DVC remote '$(IMPORT_REMOTE)', see 'dvc remote list'" >&2; exit 1; }
	mkdir -p $(dir $(IMPORT_DEST))
	$(DVC) import-url remote://$(IMPORT_REMOTE)/$(IMPORT_PATH) $(IMPORT_DEST)
	@echo "imported $(IMPORT_DEST) - add it to the INPUT section and commit the .dvc file"

# Download the DVC-tracked input files from the SVN remotes; see "Input data (DVC)" in the README.
# `dvc update` re-pins every import to the current state of the source, so pointer files of inputs
# that changed on the SVN are rewritten: they are listed at the end, commit them only on purpose.
# Do not add --no-download, it writes pointer files with an empty hash.
input-data:
	@command -v $(DVC) >/dev/null || { echo "$(DVC) not found; run: make python-env" >&2; exit 1; }
	$(DVC) update -R input
	@git status --short -- input | grep '\.dvc$$' && echo "the .dvc files above changed: the source moved on, commit them only if you want the new version" || true

prepare-network-and-counts: $(NETWORK_MATSIM_PT) $(VMZ_COUNTS)
	echo done

prepare-freight: $(BERLIN_BRANDENBURG_LONGHAULFREIGHT) $(BERLIN_SMALLSCALE_COMMERCIAL_FROZEN)

prepare-calibration: $(BERLIN_CADYTS_INPUT) $(NETWORK_MATSIM_PT) $(VMZ_COUNTS)
	#make -Bndri prepare-calibration | make2graph | gv2gml -o prepare-calibration_graph.gml
	echo "Done"
	
prepare-run-cadyts: $(BERLIN_CADYTS_OUTPUT) $(NETWORK_MATSIM_PT) $(VMZ_COUNTS)
	echo "done"

prepare-initial: $(BERLIN_PLANS_INITIAL) $(NETWORK_MATSIM_PT)
	#make -Bndri prepare-initial | make2graph | gv2gml -o prepare-initial_graph.gml
	echo "Done"

prepare-asc-calibration: $(BERLIN_ASC_CALIB_PARAMS)
	echo "calibrated mode parameters written to $(BERLIN_ASC_CALIB_PARAMS)"

# Evaluate the OD matrix generation step: stop distance distribution, how well the destination constrained
# gravity model reproduces the origin potentials, and the realised distance decay.
$(FREIGHT_OD_REPORT): $(BERLIN_SMALLSCALE_COMMERCIAL) $(BB_ZONES_VKZ_4326) | setup
	$(JAVA_CP) org.matsim.analysis.CommercialOdMatrixAnalysis\
	 --calculated-data $(COMMERCIAL_TRAFFIC_OUT)/calculatedData\
	 --shp $(word 2,$^)\
	 --shp-crs "EPSG:4326"\
	 --zone-id-column "id"\
	 --target-crs $(CRS)\
	 --output $(FREIGHT_ANALYSIS_OUT)

# Evaluate the carrier plan step: stops per vehicle, fleet utilisation, and the realised travel time factor
# against the 1.2 that the fleet sizing assumes.
$(FREIGHT_TOUR_REPORT): $(BERLIN_SMALLSCALE_COMMERCIAL) $(NETWORK_MATSIM) | setup
	$(JAVA_CP) org.matsim.analysis.CommercialTourAnalysis\
	 --carriers $(COMMERCIAL_TRAFFIC_OUT)/output_carriers_solvedVRP.xml.gz\
	 --vehicle-types $(COMMERCIAL_TRAFFIC_OUT)/output_carriersVehicleTypes.xml.gz\
	 --network $(word 2,$^)\
	 --output $(FREIGHT_ANALYSIS_OUT)

analyze-freight: $(FREIGHT_OD_REPORT) $(FREIGHT_TOUR_REPORT)
	echo "freight analysis written to $(FREIGHT_ANALYSIS_OUT)"

## the run config of this version, with the calibrated mode constants, is the end of the pipeline
prepare: $(BERLIN_RUN_CONFIG)
	echo "run config of $(VERSION) written to $(BERLIN_RUN_CONFIG)"
