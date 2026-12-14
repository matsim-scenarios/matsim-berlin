# Person-based accessibility experiments (Berlin, car-free city center)

SLURM launchers for `org.matsim.run.RunPersonBasedAccBerlin`, one folder per experiment
(`<date>[a-z]-<name>/`). They were moved here from the matsim-libs branch
`accessibilityBerlinAutofrei` (`contribs/accessibility/experiments/`); the runner class and JAR
names now point to matsim-berlin.

- How to build the JAR, lay out the inputs and submit: [2026-11-23a-work/README.md](2026-11-23a-work/README.md).
- Results are copied to
  `~/public-svn/matsim/scenarios/countries/de/berlin/projects/autofrei/_dev/<experiment>/` and
  analysed with the R scripts in [`src/main/R/accessibility/`](../../../R/accessibility/).
- POI inputs (hospital XMLs, `baeder.geojson`, `jobcenter.geojson`) are kept in
  `~/public-svn/matsim/scenarios/countries/de/berlin/projects/autofrei/input/`; copy them into the
  cluster input directory (`INPUT_DIR` / the run folder) as the launchers expect.

All experiments in this folder ran with the earlier matsim-libs version of the runner (MATSim
default scoring parameters with a few hard-coded Berlin values, plus a hard-coded income factor).
The runner now uses the run's output config and the same scoring parameters per person as the
simulation (income-dependent marginal utility of money), so results of new runs are not comparable
with those earlier results.
