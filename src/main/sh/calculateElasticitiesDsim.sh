#!/bin/bash --login
#SBATCH --job-name=berlin-elasticities-dsim
#SBATCH --array=0-4
#SBATCH --time=200:00:00
#SBATCH --partition=smp
#SBATCH --nodes=1
#SBATCH --ntasks=1
#SBATCH --cpus-per-task=16
#SBATCH --mem=48G
#SBATCH --output=elasticities-dsim-%A_%a.log

# Submit once with sbatch: array tasks simulate the base/experiments, then a dependent job builds the dashboard.
set -euo pipefail
# All relative paths below refer to the directory where sbatch was called, even from Slurm's spool copy.
cd -- "${SLURM_SUBMIT_DIR:?Submit this script with sbatch}"

# The current shaded JAR and calibrated 1% DSim config are expected in the submission directory.
# ${VARIABLE:-default} lets an environment variable override the value without editing this script.
jar="${RUN_JAR:-matsim-berlin.jar}"
config="${RUN_CONFIG:-berlin-v7.2-pre-2.1-1pct-dsim.config.xml}"
output="${RUN_DIR:-output/elasticities-dsim}"
# 0.9 means 10% cheaper; 1.1 means 10% more expensive. Each factor is tested separately for car and PT.
factors=(0.9 1.1)
# true: scale car distance AND daily costs by each factor; false: distance costs only.
car_daily_costs="${CAR_DAILY_COSTS:-false}"
# Array IDs must run from 0 to twice the number of factors: 2 factors -> 0-4; 3 -> 0-6.

if [[ ! -r "$jar" ]]; then
    echo "Cannot read shaded JAR: $jar. Set jar or RUN_JAR before submitting." >&2
    exit 2
fi
# Load the cluster's Java 25 module; JAVA_MODULE can select another module.
module load "${JAVA_MODULE:-java/openjdk25}"
# The supplied config uses bisect. With partitioning=metis, also load metis-5.1 before submission.
# DSim accesses an internal JDK API; pass this option to the JVM that runs MATSim.
jvm_args=(--add-exports=java.base/jdk.internal.misc=ALL-UNNAMED)
# Use the module's executable, even when an inherited JAVA_HOME still points at Java 8.
java_bin="$(command -v java)"
java_version="$("$java_bin" -XshowSettings:properties -version 2>&1 | awk '$1 == "java.specification.version" {print $3}')"
java_major="${java_version#1.}"
java_major="${java_major%%.*}"
if [[ ! "$java_major" =~ ^[0-9]+$ ]] || (( java_major < 25 )); then
    echo "Java 25+ is required; found ${java_version:-unknown} at $java_bin. Load Java 25 or set JAVA_MODULE." >&2
    exit 2
fi
echo "Using Java $java_version: $java_bin"

# Report-only mode reads completed outputs; it does not need the original scenario config or rerun simulations.
if [[ "${1:-}" == --report ]]; then
    exec srun "$java_bin" "${jvm_args[@]}" -Xmx2G -Dmatsim.preferLocalDtds=true -cp "$jar" org.matsim.analysis.ElasticitiesAnalysis \
        --output "$output"
fi

if [[ ! -r "$config" ]]; then
    echo "Cannot read config: $config (working directory: $PWD). Set RUN_CONFIG to its path on the cluster." >&2
    exit 2
fi

task="${SLURM_ARRAY_TASK_ID:?Submit as a Slurm array}"
if (( task < 0 || task > 2 * ${#factors[@]} )); then
    echo "Array task $task has no matching factor. Check --array and factors." >&2
    exit 2
fi

# Task 0 is the continued base: retain the config's input plans and iteration range, with all cost factors at 1.
car_factor=1.0
car_daily_factor=1.0
pt_factor=1.0
case "$car_daily_costs" in
    true|false) ;;
    *) echo "CAR_DAILY_COSTS must be true or false." >&2; exit 2;;
esac
# Defaults: 1=car x0.9, 2=PT x0.9, 3=car x1.1, 4=PT x1.1. Only one mode's costs change per task.
if (( task > 0 )); then
    factor="${factors[$(( (task - 1) / 2 ))]}"
    if (( task % 2 == 1 )); then car_factor="$factor"; else pt_factor="$factor"; fi
fi
if [[ "$car_daily_costs" == true ]]; then car_daily_factor="$car_factor"; fi

# Read the original costs; standard MATSim overrides are applied after Berlin's config setup.
overrides="$(python3 - "$config" "$car_factor" "$car_daily_factor" "$pt_factor" <<'PY'
import math
import sys
import xml.etree.ElementTree as ET

distance, daily, pt = map(float, sys.argv[2:])
if any(not math.isfinite(f) or f < 0 for f in (distance, daily, pt)):
    raise SystemExit("Cost factors must be finite and non-negative.")
scoring = ET.parse(sys.argv[1]).findall("./module[@name='scoring']/parameterset[@type='scoringParameters']")
if not scoring:
    raise SystemExit("Config needs scoring/scoringParameters.")
# Scale the original values in each scoring group, preserving differences between groups.
for group in scoring:
    subpop = group.find("./param[@name='subpopulation']")
    subpop = subpop.get("value") if subpop is not None else "null"
    for mode in group.findall("./parameterset[@type='modeParams']"):
        name = mode.find("./param[@name='mode']").get("value")
        costs = {"car": (("monetaryDistanceRate", distance), ("dailyMonetaryConstant", daily)),
                 "pt": (("dailyMonetaryConstant", pt),)}.get(name, ())
        for parameter, factor in costs:
            value = mode.find("./param[@name='%s']" % parameter)
            # Unchanged parameters need no override; the base therefore produces no overrides at all.
            if factor == 1 or value is None:
                continue
            value = float(value.get("value")) * factor
            if not math.isfinite(value):
                raise SystemExit("Non-finite monetary parameter: " + parameter)
            # One option/value per line is read into a Bash array below, without evaluating shell code.
            print("--config:scoring.scoringParameters[subpopulation=%s].modeParams[mode=%s].%s" % (subpop, name, parameter))
            print(format(value, ".17g"))
PY
)"
# Each task gets a separate output directory and a run ID containing no decimal points.
name=base
if (( task > 0 )); then
    name="car-${car_factor}"
    if [[ "$car_daily_factor" != 1.0 ]]; then name+="_carDaily-${car_daily_factor}"; fi
    name+="_pt-${pt_factor}"
fi
args=(run --config "$config" --output "$output/$name" --runId "${name//./p}")
args+=("$@")
if [[ -n "$overrides" ]]; then
    while IFS= read -r option; do args+=("$option"); done <<< "$overrides"
fi

# Submit the report directly: Slurm's spool copy is not a shared script path.
# Only task 0 submits it. afterok waits for the entire array to succeed; a failed simulation cancels the report.
if (( task == 0 )); then
    report_args=(--export=ALL --array=0 --dependency="afterok:${SLURM_ARRAY_JOB_ID:?Missing array job ID}"
        --kill-on-invalid-dep=yes --job-name=berlin-elasticities-dsim
        --partition="${SLURM_JOB_PARTITION:-smp}" --nodes=1 --ntasks=1
        --cpus-per-task=1 --mem=4G --time=01:00:00 --output=elasticities-dsim-%A_%a.log)
    if [[ -n "${SLURM_JOB_ACCOUNT:-}" ]]; then report_args+=(--account="$SLURM_JOB_ACCOUNT"); fi
    # Quote each argument for the submitted script, including paths containing spaces or apostrophes.
    printf -v report_command '%q ' srun "$java_bin" "${jvm_args[@]}" -Xmx2G -Dmatsim.preferLocalDtds=true \
        -cp "$jar" org.matsim.analysis.ElasticitiesAnalysis --output "$output"
    if ! sbatch "${report_args[@]}" <<EOF
#!/bin/bash --login
set -euo pipefail
cd -- $(printf '%q' "$SLURM_SUBMIT_DIR")
exec $report_command
EOF
    then
        echo "Could not queue the dashboard report; continuing the base simulation. Submit this script with --report after all runs finish." >&2
    fi
fi

echo "Starting DSim array task $task: car distance=$car_factor, car daily=$car_daily_factor, PT daily=$pt_factor"
# Keep the normal Berlin runner and its dashboards; only the selected monetary parameters are overridden.
exec srun "$java_bin" "${jvm_args[@]}" "-Xmx${RUN_MEMORY:-46G}" -Dmatsim.preferLocalDtds=true \
    -cp "$jar" org.matsim.run.OpenBerlinScenarioWrapper "${args[@]}"
