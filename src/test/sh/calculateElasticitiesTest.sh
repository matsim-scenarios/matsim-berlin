#!/bin/bash
# Run with: bash src/test/sh/calculateElasticitiesTest.sh [calculateElasticitiesDsim.sh]
set -euo pipefail
repo="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)"
script_name="${1:-calculateElasticities.sh}"
mkdir -p "$repo/target"
test_dir="$(mktemp -d "$repo/target/elasticity-slurm.XXXXXX")"
work="$test_dir/shared working dir"
mkdir -p "$work" "$test_dir/bin" "$test_dir/java25/bin" "$test_dir/java8/bin" "$test_dir/spool"
cp "$repo/src/main/sh/$script_name" "$test_dir/spool/slurm_script"
script="$test_dir/spool/slurm_script"

cat > "$test_dir/java25/bin/java" <<'EOF'
#!/bin/bash
echo '    java.specification.version = 25' >&2
EOF
cat > "$test_dir/java8/bin/java" <<'EOF'
#!/bin/bash
echo '    java.specification.version = 1.8' >&2
EOF
cat > "$test_dir/bin/srun" <<'EOF'
#!/bin/bash
printf '%s\n' "$PWD" "$@" > "${RUN_CAPTURE:?}"
EOF
cat > "$test_dir/bin/sbatch" <<'EOF'
#!/bin/bash
printf '%s\n' "$@" > "${SBATCH_CAPTURE:?}"
cat > "${REPORT_SCRIPT:?}"
if [[ "${FAIL_REPORT:-0}" == 1 ]]; then exit 1; fi
echo 'Submitted batch job 9001'
EOF
chmod +x "$test_dir/bin/"* "$test_dir/java25/bin/java" "$test_dir/java8/bin/java"
module() {
    [[ "$1" == load && "$2" == java/openjdk25 ]]
    export PATH="$test_dir/${TEST_JAVA_RUNTIME:-java25}/bin:$PATH"
}
export -f module
export test_dir
export PATH="$test_dir/bin:$test_dir/java8/bin:$PATH"
export JAVA_HOME="$test_dir/java8"
export SLURM_SUBMIT_DIR="$work" SLURM_ARRAY_JOB_ID=9000 SLURM_JOB_PARTITION=test-partition SLURM_JOB_ACCOUNT=test-account
export RUN_JAR="$work/model's \$price.jar" RUN_CONFIG="$work/scenario's config.xml" RUN_DIR="output/test's \$price results"
export RUN_CAPTURE="$test_dir/run-args" SBATCH_CAPTURE="$test_dir/report-args" REPORT_SCRIPT="$test_dir/report.sh"
unset RUN_ITERATIONS FAIL_REPORT CAR_DAILY_COSTS JAVA_MODULE TEST_JAVA_RUNTIME
touch "$RUN_JAR" "$RUN_CONFIG"
cat > "$RUN_CONFIG" <<'EOF'
<?xml version="1.0"?>
<config><module name="scoring">
  <parameterset type="scoringParameters">
    <param name="subpopulation" value="default"/>
    <parameterset type="modeParams"><param name="mode" value="car"/><param name="monetaryDistanceRate" value="-0.000149"/><param name="dailyMonetaryConstant" value="-5"/></parameterset>
    <parameterset type="modeParams"><param name="mode" value="pt"/><param name="dailyMonetaryConstant" value="-3"/></parameterset>
  </parameterset>
  <parameterset type="scoringParameters">
    <param name="subpopulation" value="person"/>
    <parameterset type="modeParams"><param name="mode" value="car"/><param name="monetaryDistanceRate" value="-0.0002"/><param name="dailyMonetaryConstant" value="-4"/></parameterset>
    <parameterset type="modeParams"><param name="mode" value="pt"/><param name="dailyMonetaryConstant" value="-2"/></parameterset>
    <parameterset type="modeParams"><param name="mode" value="ride"/><param name="monetaryDistanceRate" value="-0.0002"/></parameterset>
  </parameterset>
</module></config>
EOF

value() { awk -v key="$1" '$0 == key {getline; print; exit}' "$RUN_CAPTURE"; }
check_jvm_options() {
    if [[ "$script_name" == calculateElasticitiesDsim.sh ]]; then
        # The export must be a JVM option, before the main class, in simulations and report jobs.
        awk '
            $0 == "--add-exports=java.base/jdk.internal.misc=ALL-UNNAMED" {export_line = NR}
            $0 == "org.matsim.run.OpenBerlinScenarioWrapper" || $0 == "org.matsim.analysis.ElasticitiesAnalysis" {main_line = NR}
            END {exit !(export_line > 0 && main_line > export_line)}
        ' "$RUN_CAPTURE"
    fi
}
check_cost() {
    local actual
    actual="$(value "--config:scoring.scoringParameters[subpopulation=$1].modeParams[mode=$2].$3")"
    if [[ "$5" == 1.0 ]]; then
        [[ -z "$actual" ]]
    else
        awk -v actual="$actual" -v base="$4" -v factor="$5" 'BEGIN {delta=actual-base*factor; exit (actual == "" || delta > 1e-12 || delta < -1e-12)}'
    fi
}
check_run() {
    local daily="$1" name=base
    grep -Fqx -- 'org.matsim.run.OpenBerlinScenarioWrapper' "$RUN_CAPTURE"
    check_cost default car monetaryDistanceRate -0.000149 "$car"
    check_cost default car dailyMonetaryConstant -5 "$daily"
    check_cost default pt dailyMonetaryConstant -3 "$pt"
    check_cost person car monetaryDistanceRate -0.0002 "$car"
    check_cost person car dailyMonetaryConstant -4 "$daily"
    check_cost person pt dailyMonetaryConstant -2 "$pt"
    ! grep -Fq -- 'mode=ride' "$RUN_CAPTURE"
    if (( task > 0 )); then
        name="car-$car"
        if [[ "$daily" != 1.0 ]]; then name+="_carDaily-$daily"; fi
        name+="_pt-$pt"
    fi
    [[ "$(value --config)" == "$RUN_CONFIG" && "$(value --output)" == "$RUN_DIR/$name" ]]
    [[ "$(value --runId)" == "${name//./p}" ]]
}
for task in 0 1 2 3 4; do
    : > "$SBATCH_CAPTURE"
    export SLURM_ARRAY_TASK_ID="$task"
    /bin/bash "$script" > "$test_dir/task-$task.log" 2>&1
    check_jvm_options
    grep -Fqx -- "$test_dir/java25/bin/java" "$RUN_CAPTURE"
    case "$task" in
        0) car=1.0; pt=1.0;;
        1) car=0.9; pt=1.0;;
        2) car=1.0; pt=0.9;;
        3) car=1.1; pt=1.0;;
        4) car=1.0; pt=1.1;;
    esac
    check_run 1.0
    cp "$RUN_CAPTURE" "$test_dir/distance-$task.args"
    if (( task == 0 )); then
        grep -Fqx -- '--dependency=afterok:9000' "$SBATCH_CAPTURE"
        grep -Fqx -- '--partition=test-partition' "$SBATCH_CAPTURE"
        grep -Fqx -- '--account=test-account' "$SBATCH_CAPTURE"
        /bin/bash -n "$REPORT_SCRIPT"
    else
        [[ ! -s "$SBATCH_CAPTURE" ]]
    fi
done

# The optional combined car experiment uses the same multiplier for both car components.
export CAR_DAILY_COSTS=true
for task in 0 1 2 3 4; do
    export SLURM_ARRAY_TASK_ID="$task"
    /bin/bash "$script" > "$test_dir/combined-task-$task.log" 2>&1
    check_jvm_options
    case "$task" in
        1) car=0.9; pt=1.0;;
        3) car=1.1; pt=1.0;;
        2) car=1.0; pt=0.9;;
        4) car=1.0; pt=1.1;;
        0) car=1.0; pt=1.0;;
    esac
    check_run "$car"
    cp "$RUN_CAPTURE" "$test_dir/combined-$task.args"
done
export CAR_DAILY_COSTS=invalid
: > "$RUN_CAPTURE"
: > "$SBATCH_CAPTURE"
if /bin/bash "$script" > "$test_dir/invalid-car-daily.log" 2>&1; then exit 1; fi
grep -Fq -- 'CAR_DAILY_COSTS must be true or false' "$test_dir/invalid-car-daily.log"
[[ ! -s "$RUN_CAPTURE" && ! -s "$SBATCH_CAPTURE" ]]
unset CAR_DAILY_COSTS

# No original script exists in the working directory. Execute the submitted report payload itself.
/bin/bash "$REPORT_SCRIPT"
check_jvm_options
grep -Fqx -- "$test_dir/java25/bin/java" "$RUN_CAPTURE"
grep -Fqx -- "$work" "$RUN_CAPTURE"
grep -Fqx -- "$RUN_JAR" "$RUN_CAPTURE"
grep -Fqx -- 'org.matsim.analysis.ElasticitiesAnalysis' "$RUN_CAPTURE"
[[ "$(value --output)" == "$RUN_DIR" ]]

# A scheduler error must not stop the continued base.
export SLURM_ARRAY_TASK_ID=0 FAIL_REPORT=1
/bin/bash "$script" > "$test_dir/report-failure.log" 2>&1
[[ "$(value --output)" == "$RUN_DIR/base" ]]
grep -Fq -- 'continuing the base simulation' "$test_dir/report-failure.log"
unset FAIL_REPORT

# Invalid XML must stop before submitting a dependent report or starting a simulation.
saved_config="$RUN_CONFIG"
export RUN_CONFIG="$work/broken.config.xml"
printf '<config>' > "$RUN_CONFIG"
: > "$RUN_CAPTURE"
: > "$SBATCH_CAPTURE"
if /bin/bash "$script" > "$test_dir/broken-config.log" 2>&1; then exit 1; fi
[[ ! -s "$RUN_CAPTURE" && ! -s "$SBATCH_CAPTURE" ]]
export RUN_CONFIG="$saved_config"

# A normal root scoring set has no subpopulation parameter.
export RUN_CONFIG="$work/root.config.xml" SLURM_ARRAY_TASK_ID=1
cat > "$RUN_CONFIG" <<'EOF'
<config><module name="scoring"><parameterset type="scoringParameters">
  <parameterset type="modeParams"><param name="mode" value="car"/><param name="monetaryDistanceRate" value="-0.000149"/></parameterset>
  <parameterset type="modeParams"><param name="mode" value="pt"/><param name="dailyMonetaryConstant" value="-3"/></parameterset>
</parameterset></module></config>
EOF
/bin/bash "$script" > "$test_dir/root-config.log" 2>&1
check_cost null car monetaryDistanceRate -0.000149 0.9
cp "$RUN_CAPTURE" "$test_dir/root.args"
export RUN_CONFIG="$saved_config"

# Reject Java 8 before any job submission or simulation, even with a readable JAR and config.
export TEST_JAVA_RUNTIME=java8 PATH="$test_dir/bin:$test_dir/java8/bin:$PATH"
: > "$RUN_CAPTURE"
: > "$SBATCH_CAPTURE"
if /bin/bash "$script" > "$test_dir/java8.log" 2>&1; then exit 1; fi
grep -Fq -- 'Java 25+ is required; found 1.8' "$test_dir/java8.log"
[[ ! -s "$RUN_CAPTURE" && ! -s "$SBATCH_CAPTURE" ]]
unset TEST_JAVA_RUNTIME

# An unavailable config fails clearly, but report-only mode does not need the input config.
export JAVA_MODULE=java/openjdk25 RUN_CONFIG="$work/missing.config.xml"
if /bin/bash "$script" > "$test_dir/missing-config.log" 2>&1; then exit 1; fi
grep -Fq -- 'Set RUN_CONFIG to its path on the cluster' "$test_dir/missing-config.log"
[[ ! -s "$RUN_CAPTURE" && ! -s "$SBATCH_CAPTURE" ]]
unset SLURM_ARRAY_TASK_ID
/bin/bash "$script" --report > "$test_dir/manual-report.log" 2>&1
check_jvm_options
grep -Fqx -- 'org.matsim.analysis.ElasticitiesAnalysis' "$RUN_CAPTURE"
[[ ! -s "$SBATCH_CAPTURE" ]]
echo "PASS ($script_name): distance-only and combined car costs, five runs, JVM options, Java module selection, config checks, inline report, quoted paths, and report submission failure. Logs: $test_dir"
