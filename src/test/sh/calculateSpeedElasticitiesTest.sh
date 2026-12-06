#!/bin/bash
# Checks both launchers with fake Slurm/Java commands; does not simulate or need Python.
set -euo pipefail
repo="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)"
mkdir -p "$repo/target"
check_dir="$(mktemp -d "$repo/target/speed-slurm.XXXXXX")"
mkdir -p "$check_dir/bin" "$check_dir/shared work" "$check_dir/spool"
cat > "$check_dir/bin/java" <<'EOF'
#!/bin/bash
exit 0
EOF
cat > "$check_dir/bin/srun" <<'EOF'
#!/bin/bash
if [[ " $* " == *' org.matsim.prepare.PrepareSpeedExperiment '* ]]; then
    printf '%s\n' "$@" > "$PREP_CAPTURE"
    output=""; mode=""
    while (( $# )); do
        case "$1" in --output) output="$2"; shift;; --mode) mode="$2"; shift;; esac
        shift
    done
    mkdir -p "$output"
    : > "$output/run.args"
    if [[ "$mode" == car ]]; then
        printf '%s\n' '--config:network.inputNetworkFile' "$output/a network's file.xml" > "$output/run.args"
    elif [[ "$mode" == walk ]]; then
        printf '%s\n' '--config:routing.teleportedModeParameters[mode=walk].teleportedModeSpeed' '1.23' > "$output/run.args"
    elif [[ "$mode" == bike ]]; then
        printf '%s\n' '--config:vehicles.vehiclesFile' "$output/a vehicle's file.xml" > "$output/run.args"
    fi
else
    printf '%s\n' "$@" > "$RUN_CAPTURE"
fi
EOF
cat > "$check_dir/bin/sbatch" <<'EOF'
#!/bin/bash
printf '%s\n' "$@" > "$SBATCH_CAPTURE"
cat > "$REPORT_SCRIPT"
if [[ "${FAIL_REPORT:-0}" == 1 ]]; then exit 1; fi
echo 'Submitted batch job 9001'
EOF
chmod +x "$check_dir/bin/"*
module() { [[ "$1" == load && "$2" == java/openjdk25 ]]; }
export -f module
export PATH="$check_dir/bin:$PATH" SLURM_SUBMIT_DIR="$check_dir/shared work"
export RUN_JAR="$SLURM_SUBMIT_DIR/model's jar.jar" RUN_CONFIG="$SLURM_SUBMIT_DIR/base config.xml"
export RUN_DIR="output/speed's results" SLURM_ARRAY_JOB_ID=9000 SLURM_ARRAY_TASK_MIN=0
export SLURM_JOB_PARTITION=test-partition SLURM_JOB_ACCOUNT=test-account
export RUN_CAPTURE="$check_dir/run.args" PREP_CAPTURE="$check_dir/prep.args"
export SBATCH_CAPTURE="$check_dir/sbatch.args" REPORT_SCRIPT="$check_dir/report.sh"
unset JAVA_MODULE FAIL_REPORT
touch "$RUN_JAR" "$RUN_CONFIG"
value() { awk -v key="$1" '$0 == key {getline; print; exit}' "$2"; }
for script in calculateSpeedElasticities.sh calculateSpeedElasticitiesDsim.sh; do
    cp "$repo/src/main/sh/$script" "$check_dir/spool/slurm_script"
    for task in {0..6}; do
        export SLURM_ARRAY_TASK_ID="$task"
        : > "$SBATCH_CAPTURE"
        /bin/bash "$check_dir/spool/slurm_script" --walk-bike-taste-range=-3,3 > "$check_dir/$script-$task.log" 2>&1
        case "$task" in
            0) mode=base; factor=1.0; name=base;;
            1) mode=bike; factor=0.9; name=bike-0.9;;
            2) mode=car; factor=0.9; name=car-0.9;;
            3) mode=walk; factor=0.9; name=walk-0.9;;
            4) mode=bike; factor=1.1; name=bike-1.1;;
            5) mode=car; factor=1.1; name=car-1.1;;
            6) mode=walk; factor=1.1; name=walk-1.1;;
        esac
        [[ "$(value --mode "$PREP_CAPTURE")" == "$mode" && "$(value --factor "$PREP_CAPTURE")" == "$factor" ]]
        [[ "$(value --config "$RUN_CAPTURE")" == "$RUN_CONFIG" && "$(value --output "$RUN_CAPTURE")" == "$RUN_DIR/$name" ]]
        grep -Fqx org.matsim.run.OpenBerlinScenarioWrapper "$RUN_CAPTURE"
        [[ "$(value --reset-routes "$RUN_CAPTURE")" == car,ride,walk,bike ]]
        grep -Fqx -- '--walk-bike-taste-range=-3,3' "$RUN_CAPTURE"
        case "$mode" in
            car) [[ "$(value --config:network.inputNetworkFile "$RUN_CAPTURE")" == "$RUN_DIR-inputs/$name/a network's file.xml" ]];;
            bike) [[ "$(value --config:vehicles.vehiclesFile "$RUN_CAPTURE")" == "$RUN_DIR-inputs/$name/a vehicle's file.xml" ]];;
            walk) [[ "$(value '--config:routing.teleportedModeParameters[mode=walk].teleportedModeSpeed' "$RUN_CAPTURE")" == 1.23 ]];;
        esac
        if [[ "$script" == *Dsim* ]]; then grep -Fqx -- '--add-exports=java.base/jdk.internal.misc=ALL-UNNAMED' "$RUN_CAPTURE"; fi
        if (( task == 0 )); then
            grep -Fqx -- '--dependency=afterok:9000' "$SBATCH_CAPTURE"
            grep -Fqx -- '--cpus-per-task=1' "$SBATCH_CAPTURE"
            grep -Fqx -- '--account=test-account' "$SBATCH_CAPTURE"
        else [[ ! -s "$SBATCH_CAPTURE" ]]; fi
    done
    /bin/bash "$REPORT_SCRIPT"
    grep -Fqx org.matsim.analysis.SpeedElasticitiesAnalysis "$RUN_CAPTURE"
    if grep -Fq -- '--walk-bike-taste-range' "$RUN_CAPTURE"; then exit 1; fi
    grep -Fqx -- "$RUN_DIR/base" "$RUN_CAPTURE"
    for name in bike-0.9 car-0.9 walk-0.9 bike-1.1 car-1.1 walk-1.1; do grep -Fqx -- "$RUN_DIR/$name" "$RUN_CAPTURE"; done

    # Retrying just one failed task also queues a report of all expected runs.
    export SLURM_ARRAY_TASK_ID=1 SLURM_ARRAY_TASK_MIN=1
    /bin/bash "$check_dir/spool/slurm_script" > "$check_dir/retry.log" 2>&1
    grep -Fqx -- '--dependency=afterok:9000' "$SBATCH_CAPTURE"
    if grep -Fq -- '--walk-bike-taste-range' "$RUN_CAPTURE"; then exit 1; fi
    export FAIL_REPORT=1
    /bin/bash "$check_dir/spool/slurm_script" > "$check_dir/report-failure.log" 2>&1
    grep -Fq 'continuing the simulation' "$check_dir/report-failure.log"
    unset FAIL_REPORT
    export SLURM_ARRAY_TASK_MIN=0

    # Refuse to overwrite an existing result before preparation or job submission.
    mkdir -p "$SLURM_SUBMIT_DIR/$RUN_DIR/bike-0.9"
    : > "$PREP_CAPTURE"; : > "$SBATCH_CAPTURE"
    if /bin/bash "$check_dir/spool/slurm_script" > "$check_dir/existing.log" 2>&1; then exit 1; fi
    [[ ! -s "$PREP_CAPTURE" && ! -s "$SBATCH_CAPTURE" ]]
    rmdir "$SLURM_SUBMIT_DIR/$RUN_DIR/bike-0.9"

    # Report-only mode needs the completed outputs, not the original input config.
    saved_config="$RUN_CONFIG"
    export RUN_CONFIG="$check_dir/missing.xml"
    /bin/bash "$check_dir/spool/slurm_script" --report > "$check_dir/manual.log" 2>&1
    grep -Fqx org.matsim.analysis.SpeedElasticitiesAnalysis "$RUN_CAPTURE"
    export RUN_CONFIG="$saved_config"
done
echo "PASS: seven speed runs, prepared overrides, output guards, QSim/DSim options, automatic and retry reports, quoted paths, submission failures and report-only mode. Logs: $check_dir"
