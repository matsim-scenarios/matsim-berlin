#!/bin/bash --login
#SBATCH --job-name=berlin-speed-dashboard
#SBATCH --time=01:00:00
#SBATCH --partition=smp
#SBATCH --nodes=1
#SBATCH --ntasks=1
#SBATCH --cpus-per-task=1
#SBATCH --mem=4G
#SBATCH --output=speed-dashboard-%j.log

# Report-only job: use saved configs, persons, trips, vehicles and networks; no simulation is started.
set -euo pipefail
cd -- "${SLURM_SUBMIT_DIR:?Submit this script with sbatch}"
# RUN_DIR is the parent/report directory; BASE_RUN can select a baseline stored elsewhere.
jar="${RUN_JAR:-matsim-berlin-7.2-SNAPSHOT-v7.1.1-153-g7d25452.jar}"
output="${RUN_DIR:-output/speed-elasticities-rerouted}"
base="${BASE_RUN:-$output/base}"
# Leave this list empty to discover experiments under output, or list only the runs to compare.
experiments=(
    # "/runs/faster-bike"
    # "/runs/slower-car"
)
module load "${JAVA_MODULE:-java/openjdk25}"
[[ -r "$jar" ]] || { echo "Cannot read JAR: $jar (set RUN_JAR)" >&2; exit 2; }
args=(--base "$base" --output "$output")
if (( ${#experiments[@]} )); then args+=("${experiments[@]}"); fi
# The speed entry point delegates to ElasticitiesAnalysis --speed and writes analysis/elasticities/*.csv.
exec srun java -Xmx2G -Dmatsim.preferLocalDtds=true -cp "$jar" \
    org.matsim.analysis.SpeedElasticitiesAnalysis "${args[@]}"
