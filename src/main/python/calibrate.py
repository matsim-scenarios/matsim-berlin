#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""Calibrate the alternative specific constants (ASC) of the mode choice against the SrV mode shares.

This is the outer loop: each trial runs the scenario with one set of constants, reads the resulting
mode shares, and derives the constants of the next trial from them. It is driven from the Makefile
(`make prepare-asc-calibration`), which builds the config, points it at the population of the
requested sample size and gives every sample size its own run directory, so that the ensembles of
different sample sizes can live in the tree next to each other.

Needs the calibration extra of the matsim python tools; run `make python-env` to get it.
"""

import argparse
import glob
import os
import shutil
import sys

from matsim.calibration import create_calibration, ASCCalibrator, utils

modes = ["walk", "car", "pt", "bike", "ride"]
fixed_mode = "walk"

# Starting point of the calibration, what the first trial uses: v7.1's constants, unless --initial
# gives others (the Makefile does, per sample).
initial = {
    "bike": -1.0925403188187748,
    "pt": -1.1827952556051875,
    "car": -2.0901447661509565,
    "ride": -5.783899879391965
}

# modal split according to SrV 2018 (shared-svn/projects/matsim-berlin/data/SrV)
# Also see https://www.berlin.de/sen/uvk/presse/pressemitteilungen/2020/pressemitteilung.906382.php
# The calibration only considers persons living in Berlin
target = {
    "walk": 0.296769,
    "bike": 0.177878,
    "pt": 0.265073,
    "car": 0.200673,
    "ride": 0.059607
}

# TODO perhaps this can/should be moved to the matsim python package
class PersonASCCalibrator(ASCCalibrator):
    """Apply ASC updates only to the person scoring set."""

    def update_config(self, study, trial, prefix, config):
        sets = config.setdefault("scoring", {}).setdefault("scoringParameters", [])
        person = next((s for s in sets if s["subpopulation"] == "person"), None)
        if person is None:
            person = {"subpopulation": "person", "modeParams": []}
            sets.append(person)
        person.setdefault("modeParams", [])
        scoped = {"scoring": {"scoringParameters": [person]}}
        super().update_config(study, trial, prefix, scoped)


def capped_rate(learning_rate, max_step):
    """Learning rate for the calibrator: constant, but scaled down so that no constant moves by more than max_step.

    The update is a full Newton step for shares that move by 1 in log per util of constant. Where they move by
    more, a rate of 1 overshoots by that factor and the shares flip between trials. Far from the target the log
    share errors are large, and the capped step keeps the shares out of saturation.
    """
    def rate(n, param, step, *args):
        if step == 0:
            return learning_rate
        return min(learning_rate, max_step / abs(step))
    return rate


def parse_constants(s):
    """Parses mode=constant pairs, separated by commas."""
    pairs = (p.split("=") for p in s.split(","))
    constants = {mode.strip(): float(value) for mode, value in pairs}
    if set(constants) != set(initial):
        raise ValueError("Expected constants for %s, got %s" % (sorted(initial), sorted(constants)))
    return constants


def filter_persons(persons):
    df = persons[(persons.subpopulation == "person") & persons.person.str.startswith("berlin")]
    print("Filtered %s persons" % len(df))
    return df


def filter_modes(df):
    return df[df.main_mode.isin(modes)]


def resolve_jar(pattern):
    """The Makefile refers to the jar by a glob, because its name carries the git revision."""
    jars = glob.glob(pattern)
    if len(jars) != 1:
        raise ValueError("Expected exactly one jar matching %s, found: %s" % (pattern, jars))
    return os.path.abspath(jars[0])


def write_calibrated_params(study, output, output_plans):
    """Copy the parameters of the best trial, and link its output population, to where the Makefile expects them."""
    completed = utils.completed_trials(study)
    if not completed:
        raise RuntimeError("No trial of the study completed, no parameters to write.")

    # multi objective study: one error per mode, so rank by their sum
    best = min(completed, key=lambda t: sum(abs(v) for v in t.values))
    params = os.path.join("params", "run%d.yaml" % best.number)

    print("Best trial is %d, total absolute error %.4f" % (best.number, sum(abs(v) for v in best.values)))
    for mode in modes:
        print("  %-5s share %.4f (target %.4f)" % (mode, best.user_attrs["%s_share" % mode], target[mode]))

    shutil.copyfile(params, output)
    print("Calibrated mode parameters written to %s" % output)

    # The trials are chained, each starting from the output plans of an earlier one, so this is the end of
    # that chain and the population that goes with the constants. Linked rather than copied: it is large.
    plans = glob.glob(os.path.join("runs", "%03d" % best.number, "*.output_plans.xml.gz"))
    if len(plans) != 1:
        raise RuntimeError("Expected one output population of trial %d, found: %s" % (best.number, plans))
    if os.path.lexists(output_plans):
        os.remove(output_plans)
    try:
        os.link(plans[0], output_plans)
    except OSError:
        shutil.copyfile(plans[0], output_plans)
    print("Output population of trial %d linked to %s" % (best.number, output_plans))


def main():
    parser = argparse.ArgumentParser(description=__doc__,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--jar", required=True, help="Path of the scenario jar, may be a glob.")
    parser.add_argument("--config", required=True, help="Config of the runs, see the Makefile.")
    parser.add_argument("--run-dir", required=True,
                        help="Directory holding the study of this calibration: its database, the "
                             "parameters and the output of every run. One per sample size.")
    parser.add_argument("--output", required=True,
                        help="Where to write the parameters of the best trial.")
    parser.add_argument("--output-plans", required=True,
                        help="Where to put the output population of the best trial.")
    parser.add_argument("--trials", type=int, default=10,
                        help="Number of runs to add to the study. A study that is already in "
                             "--run-dir is continued, not restarted.")
    parser.add_argument("--jvm-args", default="-Xmx60G -Xms60G -XX:+AlwaysPreTouch -XX:+UseParallelGC "
                                               "--add-exports java.base/jdk.internal.misc=ALL-UNNAMED",
                        help="Options of the JVM. dsim needs the --add-exports, see the README.")
    parser.add_argument("--args", default="", help="Further arguments for the scenario.")
    parser.add_argument("--base-params", default=None,
                        help="Yaml with the estimated parameters of the choice model, used as the "
                             "base of every trial. Without it the config carries them.")
    parser.add_argument("--initial", type=parse_constants, default=initial,
                        help="Constants of the first trial, as mode=constant pairs separated by commas, "
                             "for %s. Default: v7.1's." % ", ".join(sorted(initial)))
    parser.add_argument("--lr", type=float, default=0.25, help="Learning rate of the constants, constant.")
    parser.add_argument("--max-step", type=float, default=0.4,
                        help="Largest change of a constant from one trial to the next, in utils.")
    parser.add_argument("--study-name", default="calib")
    parser.add_argument("--quiet", action="store_true",
                        help="Swallow the output of the scenario runs instead of passing it through.")

    args = parser.parse_args()

    jar = resolve_jar(args.jar)
    config = os.path.abspath(args.config)
    base_params = os.path.abspath(args.base_params) if args.base_params else None
    output = os.path.abspath(args.output)
    output_plans = os.path.abspath(args.output_plans)

    # create_calibration puts the study database, the parameters and the runs into the working
    # directory, so the working directory is what separates the sample sizes from each other.
    run_dir = os.path.abspath(args.run_dir)
    os.makedirs(run_dir, exist_ok=True)
    os.chdir(run_dir)

    study, obj = create_calibration(
        args.study_name,
        PersonASCCalibrator(modes, args.initial, target, fixed_mode=fixed_mode,
                            lr=capped_rate(args.lr, args.max_step)),
        jar,
        config,
        args=args.args,
        jvm_args=args.jvm_args,
        transform_persons=filter_persons,
        transform_trips=filter_modes,
        base_params=base_params,
        chain_runs=utils.default_chain_scheduler,
        debug=not args.quiet
    )

    study.optimize(obj, args.trials)

    write_calibrated_params(study, output, output_plans)


if __name__ == "__main__":
    sys.exit(main())
