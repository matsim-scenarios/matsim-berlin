#!/bin/bash --login
#SBATCH --job-name=berlin-speed-elasticities-dsim
#SBATCH --array=0-6
#SBATCH --time=200:00:00
#SBATCH --partition=smp
#SBATCH --nodes=1
#SBATCH --ntasks=1
#SBATCH --cpus-per-task=16
#SBATCH --mem=48G
#SBATCH --output=speed-elasticities-dsim-%A_%a.log

# Workflow: prepare one task's speed settings, run the normal scenario, then report after all tasks succeed.
set -euo pipefail
# Relative paths resolve from the submission directory, not Slurm's temporary script location.
cd -- "${SLURM_SUBMIT_DIR:?Submit this script with sbatch}"

# RUN_JAR, RUN_CONFIG and RUN_DIR override these defaults without editing the script.
# Use a freshly rebuilt JAR containing the --reset-routes option and speed preparation.
jar="${RUN_JAR:-matsim-berlin-7.2-SNAPSHOT-v7.1.1-153-g7d25452.jar}"
config="${RUN_CONFIG:-berlin-v7.2-pre-2.1-1pct-dsim.config.xml}"
output="${RUN_DIR:-output/speed-elasticities-dsim-rerouted}"
# Each pair is separate: bike vehicle cap, free-flow speed on links allowing car, or walk routing speed.
modes=(bike car walk)
# 0.9 reduces the speed parameter by 10%; 1.1 increases it by 10%.
factors=(0.9 1.1)
# Array IDs: 0 through modes * factors. The defaults produce seven runs.
module load "${JAVA_MODULE:-java/openjdk25}"
java_bin="$(command -v java)"
[[ -r "$jar" ]] || { echo "Cannot read JAR: $jar (set RUN_JAR)" >&2; exit 2; }
jvm_args=(--add-exports=java.base/jdk.internal.misc=ALL-UNNAMED)
# DSim needs access to this internal JDK API. The supplied config uses bisect partitioning.

# Explicit inputs also make a retry of one failed task report all the expected runs.
report_args=(--base "$output/base" --output "$output")
for factor in "${factors[@]}"; do
    for mode in "${modes[@]}"; do report_args+=("$output/$mode-$factor"); done
done
# Regenerate the dashboard from saved outputs without preparing inputs or starting simulations.
if [[ "${1:-}" == --report ]]; then
    exec srun "$java_bin" "${jvm_args[@]}" -Xmx2G -Dmatsim.preferLocalDtds=true -cp "$jar" \
        org.matsim.analysis.SpeedElasticitiesAnalysis "${report_args[@]}"
fi

[[ -r "$config" ]] || { echo "Cannot read config: $config (set RUN_CONFIG)" >&2; exit 2; }
task="${SLURM_ARRAY_TASK_ID:?Submit as a Slurm array}"
if [[ ! "$task" =~ ^[0-9]+$ ]] || (( task > ${#modes[@]} * ${#factors[@]} )); then
    echo "Array task $task has no matching mode/factor. Check --array, modes and factors." >&2; exit 2
fi
# Task 0 keeps all original speed settings and runs from the same input plans as the experiments.
mode=base
factor=1.0
name=base
# Cycle through all modes for each factor: defaults 1/2/3 = bike/car/walk x0.9, 4/5/6 = x1.1.
if (( task > 0 )); then
    mode="${modes[$(( (task - 1) % ${#modes[@]} ))]}"
    factor="${factors[$(( (task - 1) / ${#modes[@]} ))]}"
    name="$mode-$factor"
fi
[[ ! -e "$output/$name" ]] || { echo "Output already exists: $output/$name. Move it outside $output before retrying." >&2; exit 2; }

# Prepare only inputs, outside the run directory so MATSim can create its own output.
# Preparation writes a network/vehicle copy or a walking-speed override; source files remain untouched.
prepared="$output-inputs/$name"
srun "$java_bin" "${jvm_args[@]}" -Xmx2G -Dmatsim.preferLocalDtds=true -cp "$jar" \
    org.matsim.prepare.PrepareSpeedExperiment --config "$config" --output "$prepared" --mode "$mode" --factor "$factor"
# Reroute all retained plans with current settings, including the base; old teleported times must not survive.
args=(run --config "$config" --output "$output/$name" --runId "${name//./p}" --reset-routes car,ride,walk,bike)
# Optional runner arguments apply to every task, including the base (e.g. --walk-bike-taste-range=-3,3).
args+=("$@")
# run.args contains one argument per line. The base file is empty, so it adds no overrides.
while IFS= read -r option; do args+=("$option"); done < "$prepared/run.args"

# Queue once per submission, including a partial array used to retry a failed run.
# afterok waits for the whole submitted array; explicit report inputs also require the other expected runs.
if (( task == ${SLURM_ARRAY_TASK_MIN:-0} )); then
    scheduler_args=(--export=ALL --array=0 --dependency="afterok:${SLURM_ARRAY_JOB_ID:?Missing array job ID}"
        --kill-on-invalid-dep=yes --job-name=berlin-speed-report-dsim
        --partition="${SLURM_JOB_PARTITION:-smp}" --nodes=1 --ntasks=1
        --cpus-per-task=1 --mem=4G --time=01:00:00 --output=speed-elasticities-dsim-%A_%a.log)
    if [[ -n "${SLURM_JOB_ACCOUNT:-}" ]]; then scheduler_args+=(--account="$SLURM_JOB_ACCOUNT"); fi
    # Quote arguments for the dependent job so paths with spaces/apostrophes remain intact.
    printf -v report_command '%q ' srun "$java_bin" "${jvm_args[@]}" -Xmx2G -Dmatsim.preferLocalDtds=true \
        -cp "$jar" org.matsim.analysis.SpeedElasticitiesAnalysis "${report_args[@]}"
    if ! sbatch "${scheduler_args[@]}" <<EOF
#!/bin/bash --login
set -euo pipefail
cd -- $(printf '%q' "$SLURM_SUBMIT_DIR")
exec $report_command
EOF
    then
        echo "Could not queue the speed dashboard; continuing the simulation. Submit with --report after all runs finish." >&2
    fi
fi

echo "Starting speed experiment: $name ($mode speed factor $factor)"
# The normal Berlin runner supplies the scenario defaults and its usual dashboards.
exec srun "$java_bin" "${jvm_args[@]}" "-Xmx${RUN_MEMORY:-46G}" -Dmatsim.preferLocalDtds=true \
    -cp "$jar" org.matsim.run.OpenBerlinScenarioWrapper "${args[@]}"
