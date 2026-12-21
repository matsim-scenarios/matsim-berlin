# Calculate neighbor-to-neighbor bicycle demand elasticities from an overall
# speed-factor CSV.
#
# For each pair of adjacent speed factors, calculate elasticity in both
# directions. The first point in a direction is the reference, so for example
# 1.2 -> 1.3 and 1.2 -> 1.1 both use factor 1.2 as their denominator.

args <- commandArgs(trailingOnly = TRUE)
input_file <- if (length(args) >= 1L) {
  args[[1L]]
} else {
  # "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/bicycle_speed_elasticity/overall_bicycle_speed_elasticity_base-case-ctd_all_speed_factors.csv"
  # "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/bicycle_speed_elasticity/overall_bicycle_speed_elasticity_bike-teleported_all_speed_factors.csv"
  # "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/bicycle_speed_elasticity/overall_bicycle_speed_elasticity_qsim-pce-0.0_all_speed_factors.csv"
  # "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/bicycle_speed_elasticity/overall_bicycle_speed_elasticity_qsim-pce-0.01_all_speed_factors.csv"
  # "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/bicycle_speed_elasticity/overall_bicycle_speed_elasticity_qsim-pce-0.1_all_speed_factors.csv"
  # "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/bicycle_speed_elasticity/overall_bicycle_speed_elasticity_qsim-pce-0.2_all_speed_factors.csv"
  "D:/runs-svn/matsim-berlin/v6.4_bike_network_study/bicycle_speed_elasticity/overall_bicycle_speed_elasticity_qsim-pce-0.3_all_speed_factors.csv"
}
output_file <- if (length(args) >= 2L) {
  args[[2L]]
} else {
  sub("\\.csv$", "_local_elasticities.csv", input_file, ignore.case = TRUE)
}

if (!file.exists(input_file)) {
  stop("Input CSV does not exist: ", input_file, call. = FALSE)
}

data <- read.csv(input_file, check.names = FALSE, stringsAsFactors = FALSE)
required_columns <- c(
  "bike_trips_Base",
  "bike_trips_Policy",
  "base_bike_speed_m_s",
  "policy_bike_speed_m_s",
  "policy_case",
  "policy_speed_factor"
)
missing_columns <- setdiff(required_columns, names(data))
if (length(missing_columns) > 0L) {
  stop("Input CSV is missing required column(s): ",
       paste(missing_columns, collapse = ", "), call. = FALSE)
}

if (nrow(data) == 0L) {
  stop("Input CSV contains no policy runs.", call. = FALSE)
}

factor <- suppressWarnings(as.numeric(data$policy_speed_factor))
base_demand <- suppressWarnings(as.numeric(data$bike_trips_Base))
policy_demand <- suppressWarnings(as.numeric(data$bike_trips_Policy))
base_speed_m_s <- suppressWarnings(as.numeric(data$base_bike_speed_m_s))
policy_speed_m_s <- suppressWarnings(as.numeric(data$policy_bike_speed_m_s))
if (any(!is.finite(factor)) || any(factor <= 0)) {
  stop("All policy_speed_factor values must be finite and positive.", call. = FALSE)
}
if (any(!is.finite(base_demand)) || any(base_demand <= 0) ||
    any(!is.finite(policy_demand)) || any(policy_demand <= 0)) {
  stop("Base and policy bike-trip counts must be finite and positive for log elasticity.",
       call. = FALSE)
}
if (any(!is.finite(base_speed_m_s)) || any(base_speed_m_s <= 0) ||
    any(!is.finite(policy_speed_m_s)) || any(policy_speed_m_s <= 0)) {
  stop("Base and policy bike speeds in m/s must be finite and positive.",
       call. = FALSE)
}
if (anyDuplicated(factor)) {
  stop("Each policy_speed_factor must occur only once.", call. = FALSE)
}

# Add the factor-1.0 baseline as a point in the demand curve.
base_case <- as.character(data$policy_case[[1L]])
if (!grepl("-speed-factor", base_case, fixed = TRUE)) {
  stop("policy_case must contain '-speed-factor' to derive the baseline label.",
       call. = FALSE)
}
base_case <- sub("-speed-factor.*$", "-speed-factor-1.0-base", base_case)
policy_points <- data.frame(
  policy_case = as.character(data$policy_case),
  policy_speed_factor = factor,
  bike_speed_m_s = policy_speed_m_s,
  bike_trips = policy_demand,
  is_base_case = FALSE,
  stringsAsFactors = FALSE
)
base_point <- data.frame(
  policy_case = base_case,
  policy_speed_factor = 1,
  bike_speed_m_s = base_speed_m_s[[1L]],
  bike_trips = base_demand[[1L]],
  is_base_case = TRUE,
  stringsAsFactors = FALSE
)
points <- rbind(policy_points, base_point)
points <- points[order(points$policy_speed_factor), , drop = FALSE]
row.names(points) <- NULL

if (anyDuplicated(points$policy_speed_factor)) {
  stop("The policy data includes a factor-1.0 run, duplicating the base case.",
       call. = FALSE)
}

if (nrow(points) < 2L) {
  stop("At least two distinct speed factors are required.", call. = FALSE)
}

pair_rows <- list()
pair_index <- 1L
for (i in seq_len(nrow(points) - 1L)) {
  for (direction in list(c(i, i + 1L), c(i + 1L, i))) {
    reference <- direction[[1L]]
    comparison <- direction[[2L]]
    reference_factor <- points$policy_speed_factor[[reference]]
    comparison_factor <- points$policy_speed_factor[[comparison]]
    reference_speed_m_s <- points$bike_speed_m_s[[reference]]
    comparison_speed_m_s <- points$bike_speed_m_s[[comparison]]
    reference_demand <- points$bike_trips[[reference]]
    comparison_demand <- points$bike_trips[[comparison]]
    speed_percent_change <-
      (comparison_speed_m_s - reference_speed_m_s) / reference_speed_m_s
    demand_percent_change <-
      (comparison_demand - reference_demand) / reference_demand

    pair_rows[[pair_index]] <- data.frame(
      reference_case = points$policy_case[[reference]],
      reference_speed_factor = reference_factor,
      reference_bike_speed_kmh = reference_speed_m_s * 3.6,
      reference_bike_trips = reference_demand,
      reference_is_base_case = points$is_base_case[[reference]],
      comparison_case = points$policy_case[[comparison]],
      comparison_speed_factor = comparison_factor,
      comparison_bike_speed_kmh = comparison_speed_m_s * 3.6,
      comparison_bike_trips = comparison_demand,
      comparison_is_base_case = points$is_base_case[[comparison]],
      speed_percent_change = speed_percent_change,
      demand_percent_change = demand_percent_change,
      local_elasticity = demand_percent_change / speed_percent_change,
      stringsAsFactors = FALSE
    )
    pair_index <- pair_index + 1L
  }
}

result <- do.call(rbind, pair_rows)

write.csv(result, output_file, row.names = FALSE, na = "", quote = FALSE)
message("Wrote local elasticities to: ", output_file)
