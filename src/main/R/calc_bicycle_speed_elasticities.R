# Bicycle speed elasticity by income decile and trip distance bin.
#
# Policy cases are discovered from the configured directories. Each case's
# speed factor is read from its filenames.

suppressPackageStartupMessages({
  # Load only the tidyverse components used below. Installing the full
  # tidyverse meta-package also pulls in optional graphics dependencies that
  # may need unavailable system headers on the cluster.
  library(dplyr)
  library(ggplot2)
  library(purrr)
  library(readr)
  library(stringr)
  library(tibble)
  library(tidyr)
  library(ggokabeito)
  library(patchwork)
})
# K is //sshfs.r/meinhardt@cluster-a.math.tu-berlin.de/net/ils/meinhardt/berlin-v6.4-bike-network-paper
# base_parent_dir <- "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-base-case-ctd-no-routes"
# base_parent_dir <- "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-teleported-no-routes-speed-2.98"
# base_parent_dir <- "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.0"
# base_parent_dir <- "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.01"
# base_parent_dir <- "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.1"
# base_parent_dir <- "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.2"
base_parent_dir <- "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.3"

# Enter each desired policy run directory separately. The script searches only
# inside these directories, so other output directories are not included.
# K is //sshfs.r/meinhardt@cluster-a.math.tu-berlin.de/net/ils/meinhardt/berlin-v6.4-bike-network-paper
policy_parent_dirs <- c(
  # "base-case-ctd-speed-factor-0.5" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-base-case-ctd-speed-factor-0.5-no-initial-routes",
  # "base-case-ctd-speed-factor-0.6" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-base-case-ctd-speed-factor-0.6-no-routes",
  # "base-case-ctd-speed-factor-0.7" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-base-case-ctd-speed-factor-0.7-no-routes",
  # "base-case-ctd-speed-factor-0.8" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-base-case-ctd-speed-factor-0.8-no-routes",
  # "base-case-ctd-speed-factor-0.9" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-base-case-ctd-speed-factor-0.9-no-initial-routes",
  # "base-case-ctd-speed-factor-1.1" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-base-case-ctd-speed-factor-1.1-no-routes",
  # "base-case-ctd-speed-factor-1.2" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-base-case-ctd-speed-factor-1.2-no-routes",
  # "base-case-ctd-speed-factor-1.3" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-base-case-ctd-speed-factor-1.3-no-routes",
  # "base-case-ctd-speed-factor-1.4" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-base-case-ctd-speed-factor-1.4-no-routes",
  # "base-case-ctd-speed-factor-1.5" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-base-case-ctd-speed-factor-1.5-no-routes"
  # "bike-teleported-speed-factor-0.5" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-teleported-speed-factor-0.5-no-routes-speed-2.98",
  # "bike-teleported-speed-factor-0.6" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-teleported-speed-factor-0.6-no-routes-speed-2.98",
  # "bike-teleported-speed-factor-0.7" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-teleported-speed-factor-0.7-no-routes-speed-2.98",
  # "bike-teleported-speed-factor-0.8" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-teleported-speed-factor-0.8-no-routes-speed-2.98",
  # "bike-teleported-speed-factor-0.9" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-teleported-speed-factor-0.9-no-routes-speed-2.98",
  # "bike-teleported-speed-factor-1.1" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-teleported-speed-factor-1.1-no-routes-speed-2.98",
  # "bike-teleported-speed-factor-1.2" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-teleported-speed-factor-1.2-no-routes-speed-2.98",
  # "bike-teleported-speed-factor-1.3" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-teleported-speed-factor-1.3-no-routes-speed-2.98",
  # "bike-teleported-speed-factor-1.4" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-teleported-speed-factor-1.4-no-routes-speed-2.98",
  # "bike-teleported-speed-factor-1.5" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-teleported-speed-factor-1.5-no-routes-speed-2.98"
  # "qsim-pce-0.0-speed-factor-0.5" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.0-speed-factor-0.5-no-routes",
  # "qsim-pce-0.0-speed-factor-0.6" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.0-speed-factor-0.6-no-routes",
  # "qsim-pce-0.0-speed-factor-0.7" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.0-speed-factor-0.7-no-routes",
  # "qsim-pce-0.0-speed-factor-0.8" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.0-speed-factor-0.8-no-routes",
  # "qsim-pce-0.0-speed-factor-0.9" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.0-speed-factor-0.9-no-routes",
  # "qsim-pce-0.0-speed-factor-1.1" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.0-speed-factor-1.1-no-routes",
  # "qsim-pce-0.0-speed-factor-1.2" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.0-speed-factor-1.2-no-routes",
  # "qsim-pce-0.0-speed-factor-1.3" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.0-speed-factor-1.3-no-routes",
  # "qsim-pce-0.0-speed-factor-1.4" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.0-speed-factor-1.4-no-routes",
  # "qsim-pce-0.0-speed-factor-1.5" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.0-speed-factor-1.5-no-routes"
  # "qsim-pce-0.01-speed-factor-0.5" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.01-speed-factor-0.5-no-routes",
  # "qsim-pce-0.01-speed-factor-0.6" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.01-speed-factor-0.6-no-routes",
  # "qsim-pce-0.01-speed-factor-0.7" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.01-speed-factor-0.7-no-routes",
  # "qsim-pce-0.01-speed-factor-0.8" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.01-speed-factor-0.8-no-routes",
  # "qsim-pce-0.01-speed-factor-0.9" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.01-speed-factor-0.9-no-routes",
  # "qsim-pce-0.01-speed-factor-1.1" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.01-speed-factor-1.1-no-routes",
  # "qsim-pce-0.01-speed-factor-1.2" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.01-speed-factor-1.2-no-routes",
  # "qsim-pce-0.01-speed-factor-1.3" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.01-speed-factor-1.3-no-routes",
  # "qsim-pce-0.01-speed-factor-1.4" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.01-speed-factor-1.4-no-routes",
  # "qsim-pce-0.01-speed-factor-1.5" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.01-speed-factor-1.5-no-routes"
  # "qsim-pce-0.1-speed-factor-0.5" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.1-speed-factor-0.5-no-routes",
  # "qsim-pce-0.1-speed-factor-0.6" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.1-speed-factor-0.6-no-routes",
  # "qsim-pce-0.1-speed-factor-0.7" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.1-speed-factor-0.7-no-routes",
  # "qsim-pce-0.1-speed-factor-0.8" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.1-speed-factor-0.8-no-routes",
  # "qsim-pce-0.1-speed-factor-0.9" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.1-speed-factor-0.9-no-routes",
  # "qsim-pce-0.1-speed-factor-1.1" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.1-speed-factor-1.1-no-routes",
  # "qsim-pce-0.1-speed-factor-1.2" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.1-speed-factor-1.2-no-routes",
  # "qsim-pce-0.1-speed-factor-1.3" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.1-speed-factor-1.3-no-routes",
  # "qsim-pce-0.1-speed-factor-1.4" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.1-speed-factor-1.4-no-routes",
  # "qsim-pce-0.1-speed-factor-1.5" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.1-speed-factor-1.5-no-routes"
  # "qsim-pce-0.2-speed-factor-0.5" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.2-speed-factor-0.5-no-routes",
  # "qsim-pce-0.2-speed-factor-0.6" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.2-speed-factor-0.6-no-routes",
  # "qsim-pce-0.2-speed-factor-0.7" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.2-speed-factor-0.7-no-routes",
  # "qsim-pce-0.2-speed-factor-0.8" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.2-speed-factor-0.8-no-routes",
  # "qsim-pce-0.2-speed-factor-0.9" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.2-speed-factor-0.9-no-routes",
  # "qsim-pce-0.2-speed-factor-1.1" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.2-speed-factor-1.1-no-routes",
  # "qsim-pce-0.2-speed-factor-1.2" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.2-speed-factor-1.2-no-routes",
  # "qsim-pce-0.2-speed-factor-1.3" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.2-speed-factor-1.3-no-routes",
  # "qsim-pce-0.2-speed-factor-1.4" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.2-speed-factor-1.4-no-routes",
  # "qsim-pce-0.2-speed-factor-1.5" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.2-speed-factor-1.5-no-routes"
  "qsim-pce-0.3-speed-factor-0.5" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.3-speed-factor-0.5-no-routes",
  "qsim-pce-0.3-speed-factor-0.6" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.3-speed-factor-0.6-no-routes",
  "qsim-pce-0.3-speed-factor-0.7" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.3-speed-factor-0.7-no-routes",
  "qsim-pce-0.3-speed-factor-0.8" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.3-speed-factor-0.8-no-routes",
  "qsim-pce-0.3-speed-factor-0.9" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.3-speed-factor-0.9-no-routes",
  "qsim-pce-0.3-speed-factor-1.1" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.3-speed-factor-1.1-no-routes",
  "qsim-pce-0.3-speed-factor-1.2" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.3-speed-factor-1.2-no-routes",
  "qsim-pce-0.3-speed-factor-1.3" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.3-speed-factor-1.3-no-routes",
  "qsim-pce-0.3-speed-factor-1.4" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.3-speed-factor-1.4-no-routes",
  "qsim-pce-0.3-speed-factor-1.5" = "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.3-speed-factor-1.5-no-routes"
)

# Base bike speed in m/s; each policy speed is base speed * filename factor.
base_bike_speed_m_s <- 2.98

common_parent_directory <- function(paths) {
  path_parts <- strsplit(
    normalizePath(paths, winslash = "/", mustWork = TRUE),
    "/",
    fixed = TRUE
  )
  common_parts <- path_parts[[1]]
  for (parts in path_parts[-1]) {
    shared_length <- 0L
    for (i in seq_len(min(length(common_parts), length(parts)))) {
      if (common_parts[[i]] != parts[[i]]) break
      shared_length <- i
    }
    common_parts <- common_parts[seq_len(shared_length)]
  }
  if (length(common_parts) == 0L) {
    fallback_path <- "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/bicycle_speed_elasticity"
    print(paste("The base and policy directories do not share a common parent. Using a fallback path:", fallback_path))
    return(fallback_path)
  }
  paste(common_parts, collapse = "/")
}

output_dir <- file.path(
  common_parent_directory(c(base_parent_dir, unname(policy_parent_dirs))),
  "bicycle_speed_elasticity"
)

# Distance intervals are in km, left-closed and right-open, except the last.
distance_breaks_km <- c(0, 1, 2, 5, 10, 20, Inf)
distance_labels <- c("0-1 km", "1-2 km", "2-5 km", "5-10 km", "10-20 km", "20+ km")

read_matsim_csv <- function(path) {
  if (!nzchar(path) || !file.exists(path)) {
    stop("Input file does not exist or is unset: ", path, call. = FALSE)
  }
  readr::read_delim(
    file = path,
    delim = ";",
    show_col_types = FALSE,
    na = c("", "NA", "null"),
    name_repair = "minimal",
    progress = FALSE
  )
}

find_export_file <- function(parent_dir, export_type) {
  if (!dir.exists(parent_dir)) {
    stop("Input directory does not exist: ", parent_dir, call. = FALSE)
  }
  matches <- list.files(
    path = parent_dir,
    pattern = paste0("output_", export_type, "\\.csv\\.gz$"),
    full.names = TRUE,
    ignore.case = TRUE
  )
  if (length(matches) != 1L) {
    stop(
      "Expected exactly one *output_", export_type, ".csv.gz file in ",
      parent_dir, "; found ", length(matches), ".",
      call. = FALSE
    )
  }
  matches[[1]]
}

check_columns <- function(data, required, label) {
  missing <- setdiff(required, names(data))
  if (length(missing)) {
    stop(label, " is missing required column(s): ",
         paste(missing, collapse = ", "), call. = FALSE)
  }
  data
}

read_persons <- function(path, include_income = FALSE, label = "Persons") {
  required <- c("person", "subpopulation", if (include_income) "income")
  read_matsim_csv(path) %>%
    check_columns(required, label) %>%
    filter(subpopulation == "person") %>%
    transmute(
      person = as.character(person),
      income = if (include_income) parse_number(as.character(income)) else NA_real_
    ) %>%
    filter(stringr::str_detect(person, stringr::regex("berlin", ignore_case = TRUE))) %>%
    distinct(person, .keep_all = TRUE)
}

read_bike_trips <- function(path, case_name) {
  trips <- read_matsim_csv(path)
  check_columns(trips, c("person", "main_mode", "traveled_distance"),
                paste(case_name, "trips"))
  trips %>%
    transmute(
      person = as.character(person),
      main_mode = as.character(main_mode),
      distance_km = parse_number(as.character(traveled_distance)) / 1000
    ) %>%
    filter(main_mode == "bike", is.finite(distance_km), distance_km >= 0)
}

extract_speed_factor <- function(path) {
  match <- stringr::str_match(basename(path), "speed-factor-([0-9]+(?:\\.[0-9]+)?)")
  if (is.na(match[1, 2])) {
    stop("Could not find a 'speed-factor-N.N' token in policy filename: ",
         basename(path), call. = FALSE)
  }
  as.numeric(match[1, 2])
}

discover_policy_cases <- function(named_parent_dirs) {
  if (length(named_parent_dirs) == 0L || is.null(names(named_parent_dirs)) ||
      any(names(named_parent_dirs) == "")) {
    stop("Enter each policy directory in named policy_parent_dirs entries.",
         call. = FALSE)
  }
  lapply(seq_along(named_parent_dirs), function(i) {
    parent_dir <- unname(named_parent_dirs[[i]])
    case_name <- names(named_parent_dirs)[[i]]
    persons_file <- find_export_file(parent_dir, "persons")
    trips_file <- find_export_file(parent_dir, "trips")
    persons_factor <- extract_speed_factor(persons_file)
    trips_factor <- extract_speed_factor(trips_file)
    if (persons_factor != trips_factor) {
      stop("Policy persons and trips filenames specify different speed factors for '",
           case_name, "'.", call. = FALSE)
    }
    list(
      persons_file = persons_file,
      trips_file = trips_file,
      case_name = case_name
    )
  }) %>%
    set_names(names(named_parent_dirs))
}

if (!is.finite(base_bike_speed_m_s) || base_bike_speed_m_s <= 0) {
  stop("base_bike_speed_m_s must be a positive number.", call. = FALSE)
}

base_persons_file <- find_export_file(base_parent_dir, "persons")
base_trips_file <- find_export_file(base_parent_dir, "trips")
policy_cases <- discover_policy_cases(policy_parent_dirs)
base_persons <- read_persons(base_persons_file, include_income = TRUE,
                             label = "Base persons")
base_income_deciles <- base_persons %>%
  filter(is.finite(income)) %>%
  mutate(income_decile = ntile(income, 10L)) %>%
  select(person, income_decile)
if (nrow(base_income_deciles) == 0L) {
  stop("No finite incomes found for Berlin persons in subpopulation 'person'.",
       call. = FALSE)
}
base_bike_trips <- read_bike_trips(base_trips_file, "Base")

# Convert demand counts into case-to-base elasticities for the supplied groups.
make_elasticity <- function(base_summary, policy_summary, group_cols,
                            policy_case, speed_factor) {
  base_values <- base_summary %>%
    rename(
      people_Base = people,
      bike_trips_Base = bike_trips
    )
  policy_values <- policy_summary %>%
    rename(
      people_Policy = people,
      bike_trips_Policy = bike_trips
    )
  if (length(group_cols) == 0L) {
    result <- bind_cols(base_values, policy_values %>%
                          select(people_Policy, bike_trips_Policy))
  } else {
    result <- inner_join(base_values, policy_values, by = group_cols)
  }
  policy_speed_m_s <- round(base_bike_speed_m_s * speed_factor, 2)
  result %>%
    mutate(
      policy_case = policy_case,
      policy_speed_factor = speed_factor,
      speed_group = factor(
        if_else(speed_factor < 1, "Speed factor < 1.0", "Speed factor > 1.0"),
        levels = c("Speed factor < 1.0", "Speed factor > 1.0")
      ),
      base_bike_speed_m_s = base_bike_speed_m_s,
      policy_bike_speed_m_s = policy_speed_m_s,
      policy_bike_speed_kmh = round(policy_speed_m_s * 3.6, 2),
      speed_percent_change = (policy_speed_m_s - base_bike_speed_m_s) /
        base_bike_speed_m_s,
      demand_percent_change = (bike_trips_Policy - bike_trips_Base) /
        bike_trips_Base,
      elasticity = if_else(
        bike_trips_Base > 0,
        demand_percent_change / speed_percent_change,
        NA_real_
      )
    )
}

analyze_policy_case <- function(case, case_name) {
  persons_file <- case$persons_file
  trips_file <- case$trips_file
  persons_factor <- extract_speed_factor(persons_file)
  trips_factor <- extract_speed_factor(trips_file)
  if (persons_factor != trips_factor) {
    stop("Policy persons and trips filenames specify different speed factors for '",
         case_name, "'.", call. = FALSE)
  }
  speed_factor <- trips_factor
  if (!is.finite(speed_factor) || speed_factor <= 0 || speed_factor == 1) {
    stop("Policy case '", case_name,
         "' needs a positive speed factor different from 1.", call. = FALSE)
  }

  policy_persons <- read_persons(persons_file, label = paste(case_name, "persons"))
  policy_bike_trips <- read_bike_trips(trips_file, case_name)
  matched_people <- inner_join(base_persons %>% select(person),
                               policy_persons %>% select(person), by = "person")
  if (nrow(matched_people) == 0L) {
    stop("No matched Berlin persons in policy case '", case_name, "'.",
         call. = FALSE)
  }
  income_people <- matched_people %>%
    inner_join(base_income_deciles, by = "person")
  if (nrow(income_people) == 0L) {
    stop("No matched Berlin persons with base income in policy case '",
         case_name, "'.", call. = FALSE)
  }

  # Per-income-decile demand.
  income_population <- income_people %>%
    count(income_decile, name = "people")
  summarize_income <- function(trips) {
    counts <- trips %>%
      inner_join(income_people %>% select(person, income_decile), by = "person") %>%
      count(income_decile, name = "bike_trips")
    income_population %>%
      left_join(counts, by = "income_decile") %>%
      mutate(bike_trips = replace_na(bike_trips, 0L))
  }
  income_result <- make_elasticity(
    summarize_income(base_bike_trips), summarize_income(policy_bike_trips),
    "income_decile", case_name, speed_factor
  )

  # Per-distance-bin demand, over all matched Berlin persons.
  distance_population <- tibble(
    distance_bin = factor(distance_labels, levels = distance_labels),
    people = nrow(matched_people)
  )
  summarize_distance <- function(trips) {
    counts <- trips %>%
      inner_join(matched_people, by = "person") %>%
      mutate(distance_bin = cut(
        distance_km,
        breaks = distance_breaks_km,
        labels = distance_labels,
        right = FALSE,
        include.lowest = TRUE
      )) %>%
      filter(!is.na(distance_bin)) %>%
      count(distance_bin, name = "bike_trips")
    distance_population %>%
      left_join(counts, by = "distance_bin") %>%
      mutate(bike_trips = replace_na(bike_trips, 0L))
  }
  distance_result <- make_elasticity(
    summarize_distance(base_bike_trips), summarize_distance(policy_bike_trips),
    "distance_bin", case_name, speed_factor
  )

  # Per-distance-bin demand within each base-income decile.
  distance_income_population <- expand_grid(
    income_decile = income_population$income_decile,
    distance_bin = factor(distance_labels, levels = distance_labels)
  ) %>%
    left_join(income_population, by = "income_decile")
  summarize_distance_income <- function(trips) {
    counts <- trips %>%
      inner_join(income_people %>% select(person, income_decile), by = "person") %>%
      mutate(distance_bin = cut(
        distance_km,
        breaks = distance_breaks_km,
        labels = distance_labels,
        right = FALSE,
        include.lowest = TRUE
      )) %>%
      filter(!is.na(distance_bin)) %>%
      count(income_decile, distance_bin, name = "bike_trips")
    distance_income_population %>%
      left_join(counts, by = c("income_decile", "distance_bin")) %>%
      mutate(bike_trips = replace_na(bike_trips, 0L))
  }
  distance_income_result <- make_elasticity(
    summarize_distance_income(base_bike_trips),
    summarize_distance_income(policy_bike_trips),
    c("income_decile", "distance_bin"), case_name, speed_factor
  )

  # Overall demand across all bike trips by matched Berlin persons.
  summarize_overall <- function(trips) {
    n_bike_trips <- trips %>%
      inner_join(matched_people, by = "person") %>%
      nrow()
    tibble(
      people = nrow(matched_people),
      bike_trips = n_bike_trips
    )
  }
  overall_result <- make_elasticity(
    summarize_overall(base_bike_trips), summarize_overall(policy_bike_trips),
    character(), case_name, speed_factor
  )

  list(
    income = income_result,
    distance = distance_result,
    distance_income = distance_income_result,
    overall = overall_result
  )
}

case_results <- purrr::imap(policy_cases, analyze_policy_case)
income_results <- map_dfr(case_results, "income")
distance_results <- map_dfr(case_results, "distance")
distance_income_results <- map_dfr(case_results, "distance_income")
overall_results <- map_dfr(case_results, "overall")

common_policy_case_file_label <- function(policy_case_values) {
  case_roots <- unique(as.character(policy_case_values)) %>%
    stringr::str_remove("-speed-factor-.*$")
  case_roots <- case_roots[!is.na(case_roots) & nzchar(case_roots)]
  if (length(case_roots) == 0L) return("policy-cases")

  common_prefix <- case_roots[[1]]
  for (case_root in case_roots[-1]) {
    shared_length <- 0L
    max_length <- min(nchar(common_prefix), nchar(case_root))
    if (max_length > 0L) {
      for (i in seq_len(max_length)) {
        if (substr(common_prefix, i, i) != substr(case_root, i, i)) break
        shared_length <- i
      }
    }
    common_prefix <- substr(common_prefix, 1, shared_length)
  }

  # Keep the prefix at a complete hyphen/underscore-delimited component.
  while (nzchar(common_prefix)) {
    prefix_length <- nchar(common_prefix)
    at_component_boundary <- vapply(case_roots, function(case_root) {
      root_length <- nchar(case_root)
      root_length == prefix_length ||
        substr(case_root, prefix_length + 1L, prefix_length + 1L) %in% c("-", "_")
    }, logical(1))
    if (all(at_component_boundary)) break
    common_prefix <- substr(common_prefix, 1, prefix_length - 1L)
  }

  common_prefix <- stringr::str_remove(common_prefix, "[-_]+$")
  if (!nzchar(common_prefix)) return("policy-cases")
  stringr::str_replace_all(common_prefix, "[^A-Za-z0-9._-]+", "_")
}

policy_case_file_label <- common_policy_case_file_label(overall_results$policy_case)

dir.create(output_dir, recursive = TRUE, showWarnings = FALSE)
write_csv(income_results,
          file.path(output_dir,
                    paste0("bicycle_speed_elasticity_by_income_decile_",
                           policy_case_file_label,
                           "_all_speed_factors.csv")),
          na = "")
write_csv(distance_results,
          file.path(output_dir,
                    paste0("bicycle_speed_elasticity_by_distance_bin_",
                           policy_case_file_label,
                           "_all_speed_factors.csv")),
          na = "")
write_csv(distance_income_results,
          file.path(output_dir,
                    paste0("bicycle_speed_elasticity_by_distance_and_income_decile_",
                           policy_case_file_label,
                           "_all_speed_factors.csv")),
          na = "")
write_csv(overall_results,
          file.path(output_dir,
                    paste0("overall_bicycle_speed_elasticity_",
                           policy_case_file_label,
                           "_all_speed_factors.csv")),
          na = "")

theme_set(theme_minimal(base_size = 12))
income_decile_colors <- setNames(
  c("#E69F00", "#56B4E9", "#009E73", "#F0E442", "#0072B2",
    "#D55E00", "#CC79A7", "#000000", "#999999", "#A8D8F0"),
  as.character(1:10)
)

panel_y_limits <- function(limits) {
  max_value <- max(limits, na.rm = TRUE)
  upper <- max(0, (floor(max_value / 5) + 1) * 5)
  lower <- min(limits, na.rm = TRUE)
  if (lower >= upper) lower <- upper - 5
  c(lower, upper)
}

integer_y_breaks <- function(limits, n = 6) {
  value_range <- range(limits, finite = TRUE)
  raw_step <- diff(value_range) / max(1, n - 1)
  if (!is.finite(raw_step) || raw_step <= 1) {
    step <- 1
  } else {
    magnitude <- 10 ^ floor(log10(raw_step))
    scaled_step <- raw_step / magnitude
    nice_step <- if (scaled_step <= 1) 1 else if (scaled_step <= 2) 2 else
      if (scaled_step <= 5) 5 else 10
    step <- max(1, ceiling(nice_step * magnitude))
  }
  first_break <- ceiling(value_range[1] / step) * step
  last_break <- floor(value_range[2] / step) * step
  if (first_break > last_break) return(round(value_range))
  seq(first_break, last_break, by = step)
}

income_plot_data <- income_results %>% filter(is.finite(elasticity))
distance_plot_data <- distance_results %>% filter(is.finite(elasticity))
distance_income_plot_data <- distance_income_results %>% filter(is.finite(elasticity))

panel_plots <- list(
  income_lt_1 = list(),
  income_gt_1 = list(),
  distance_lt_1 = list(),
  distance_gt_1 = list(),
  distance_income_lt_1 = list(),
  distance_income_gt_1 = list()
)

for (case_name in names(policy_cases)) {
  case_income_data <- income_plot_data %>% filter(policy_case == case_name)
  case_distance_data <- distance_plot_data %>% filter(policy_case == case_name)
  case_distance_income_data <- distance_income_plot_data %>%
    filter(policy_case == case_name)
  case_metadata <- overall_results %>% filter(policy_case == case_name)
  speed_factor <- case_metadata$policy_speed_factor[[1]]
  direction_key <- if (speed_factor < 1) "lt_1" else "gt_1"

  income_plot <- ggplot(
    case_income_data,
    aes(x = factor(income_decile), y = elasticity,
        fill = factor(income_decile))
  ) +
    geom_hline(yintercept = 0, color = "grey65", linewidth = 0.4) +
    geom_col(width = 0.75) +
    scale_y_continuous(
      limits = panel_y_limits,
      breaks = integer_y_breaks,
      expand = expansion(mult = c(0.05, 0))
    ) +
    scale_fill_manual(
      values = income_decile_colors,
      name = "Income decile [Eu]",
      labels = function(deciles) paste("Decile", deciles)
    ) +
    labs(
      x = "Income decile [Eu] (base case income)",
      y = "Bicycle speed elasticity",
      title = case_name
    )

  distance_plot <- ggplot(
    case_distance_data,
    aes(x = distance_bin, y = elasticity, fill = distance_bin)
  ) +
    geom_hline(yintercept = 0, color = "grey65", linewidth = 0.4) +
    geom_col(width = 0.75) +
    scale_y_continuous(
      limits = panel_y_limits,
      breaks = integer_y_breaks,
      expand = expansion(mult = c(0.05, 0))
    ) +
    scale_fill_okabe_ito(name = "Distance bin") +
    labs(
      x = "Bicycle trip distance bin",
      y = "Bicycle speed elasticity",
      title = case_name
    ) +
    theme(axis.text.x = element_text(angle = 35, hjust = 1))

  distance_income_plot <- ggplot(
    case_distance_income_data,
    aes(
      x = distance_bin,
      y = elasticity,
      fill = factor(income_decile),
      group = factor(income_decile)
    )
  ) +
    geom_hline(yintercept = 0, color = "grey65", linewidth = 0.4) +
    geom_col(position = position_dodge(width = 0.9), width = 0.85) +
    scale_y_continuous(
      limits = panel_y_limits,
      breaks = integer_y_breaks,
      expand = expansion(mult = c(0.05, 0))
    ) +
    scale_fill_manual(
      values = income_decile_colors,
      name = "Income decile [Eu]",
      labels = function(deciles) paste("Decile", deciles),
      drop = FALSE
    ) +
    labs(
      x = "Bicycle trip distance bin",
      y = "Bicycle speed elasticity",
      title = case_name
    ) +
    theme(axis.text.x = element_text(angle = 35, hjust = 1))

  panel_plots[[paste0("income_", direction_key)]][[case_name]] <- income_plot
  panel_plots[[paste0("distance_", direction_key)]][[case_name]] <- distance_plot
  panel_plots[[paste0("distance_income_", direction_key)]][[case_name]] <-
    distance_income_plot
}

save_plot_panel <- function(plots, filename, title) {
  if (length(plots) == 0L) return(invisible(NULL))

  plot_count <- length(plots)
  ncol <- ceiling(sqrt(plot_count))
  nrow <- ceiling(plot_count / ncol)
  panel <- wrap_plots(plots, ncol = ncol, guides = "collect") +
    plot_annotation(title = title)

  ggsave(
    filename = file.path(output_dir, filename),
    plot = panel,
    width = 10 * ncol,
    height = 6 * nrow + 0.5
  )
  print(panel)
}

save_plot_panel(
  panel_plots$income_lt_1,
  paste0("bicycle_speed_elasticity_by_income_decile_",
         policy_case_file_label, "_speed-factor-lt-1.pdf"),
  "Bicycle speed elasticity by income decile - Speed factor < 1.0"
)
save_plot_panel(
  panel_plots$income_gt_1,
  paste0("bicycle_speed_elasticity_by_income_decile_",
         policy_case_file_label, "_speed-factor-gt-1.pdf"),
  "Bicycle speed elasticity by income decile - Speed factor > 1.0"
)
save_plot_panel(
  panel_plots$distance_lt_1,
  paste0("bicycle_speed_elasticity_by_distance_bin_",
         policy_case_file_label, "_speed-factor-lt-1.pdf"),
  "Bicycle speed elasticity by distance bin - Speed factor < 1.0"
)
save_plot_panel(
  panel_plots$distance_gt_1,
  paste0("bicycle_speed_elasticity_by_distance_bin_",
         policy_case_file_label, "_speed-factor-gt-1.pdf"),
  "Bicycle speed elasticity by distance bin - Speed factor > 1.0"
)
save_plot_panel(
  panel_plots$distance_income_lt_1,
  paste0("bicycle_speed_elasticity_by_distance_and_income_decile_",
         policy_case_file_label, "_speed-factor-lt-1.pdf"),
  paste("Bicycle speed elasticity by distance and income decile -",
        "Speed factor < 1.0")
)
save_plot_panel(
  panel_plots$distance_income_gt_1,
  paste0("bicycle_speed_elasticity_by_distance_and_income_decile_",
         policy_case_file_label, "_speed-factor-gt-1.pdf"),
  paste("Bicycle speed elasticity by distance and income decile -",
        "Speed factor > 1.0")
)

overall_plot_data <- overall_results %>%
  filter(is.finite(elasticity)) %>%
  arrange(policy_bike_speed_kmh)

overall_elasticity_plot <- ggplot(
  overall_plot_data,
  aes(
    x = policy_bike_speed_kmh,
    y = elasticity,
    group = 1
  )
) +
  geom_vline(
    xintercept = 10.7,
    linetype = "longdash",
    linewidth = 1
  ) +
  geom_hline(yintercept = 0, color = "grey65", linewidth = 0.4) +
  geom_line(linewidth = 1) +
  geom_point(size = 3) +
  labs(
    x = "bicycle speed [km/h]",
    y = "overall bicycle speed elasticity"
  ) +
  theme_minimal() +
  theme(
    plot.title = element_text(hjust = 0.5, size = 20),
    axis.title = element_text(size = 21),
    axis.text = element_text(size = 20),
    axis.text.x = element_text(angle = 90, vjust = 0.5, hjust = 1),
    legend.title = element_text(size = 20),
    legend.text = element_text(size = 19),
    plot.margin = margin(5, 5, 5, 5)
  )

ggsave(
  filename = file.path(
    output_dir,
    paste0("overall_bicycle_speed_elasticity_",
           policy_case_file_label, "_all_speed_factors.pdf")
  ),
  plot = overall_elasticity_plot,
  dpi = 500,
  width = 9,
  height = 9
)
print(overall_elasticity_plot)

print(overall_results)
