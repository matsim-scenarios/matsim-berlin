library(tidyverse)
library(ggokabeito)

###################################### tt per dist group plots #############################################################################################################

# read data
tt_per_dist_group_base <- read_csv(file="D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-base-case-ctd-no-routes/mean_tt_per_distance_bin.csv") %>%
  mutate(case = "network routes\n + teleported")
tt_per_dist_group_teleported <- read_csv(file="D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-teleported-no-routes-speed-2.98/mean_tt_per_distance_bin.csv") %>%
  mutate(case = "fully teleported")
tt_per_dist_group_qsim0.0 <- read_csv(file="D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.0/mean_tt_per_distance_bin.csv") %>%
  mutate(case = "qsim0.0")
tt_per_dist_group_qsim0.01 <- read_csv(file="D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.01/mean_tt_per_distance_bin.csv") %>%
  mutate(case = "qsim0.01")
tt_per_dist_group_qsim0.1 <- read_csv(file="D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.1/mean_tt_per_distance_bin.csv") %>%
  mutate(case = "qsim0.1")
tt_per_dist_group_qsim0.2 <- read_csv(file="D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.2/mean_tt_per_distance_bin.csv") %>%
  mutate(case = "qsim0.2")
tt_per_dist_group_qsim0.3 <- read_csv(file="D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.3/mean_tt_per_distance_bin.csv") %>%
  mutate(case = "qsim0.3")

distGroups <- unique(tt_per_dist_group_base$dist_group)

dist_levels <- c(
  "0.0 - 999.999999999999",
  "1000.0 - 1999.999999999999",
  "2000.0 - 4999.999999999999",
  "5000.0 - 9999.999999999998",
  "10000.0 - 20000.0",
  "20000.0 - 1.7976931348623157E308"
)

# Combine datasets
combined <- bind_rows(tt_per_dist_group_base, tt_per_dist_group_teleported, tt_per_dist_group_qsim0.0, tt_per_dist_group_qsim0.01, tt_per_dist_group_qsim0.1, tt_per_dist_group_qsim0.2, tt_per_dist_group_qsim0.3) %>%
  mutate(dist_group = factor(dist_group, levels = dist_levels)) %>%
  mutate(case = factor(case, levels = unique(case))) %>%
  mutate(mean_tt_min = round(mean_tt_s / 60, digits=2)) %>% 
  mutate(
    dist_group = recode(
      dist_group,
      "0.0 - 999.999999999999" = "0 - 0.99",
      "1000.0 - 1999.999999999999" = "1.0 - 1.99",
      "2000.0 - 4999.999999999999" = "2.0 - 4.99",
      "5000.0 - 9999.999999999998" = "5.0 - 9.99",
      "10000.0 - 20000.0" = "10.0 - 20.0",
      "20000.0 - 1.7976931348623157E308" = "> 20.0"
    )
  )
# combined_0_fare <- bind_rows(tt_per_dist_group_qsim0.2, tt_per_dist_group_qsim0.3, income_groups_0_fare_3, income_groups_0_fare_4, income_groups_0_fare_5, income_groups_general) %>%
#   mutate(incomeGroup = factor(incomeGroup, levels = distGroups)) %>%
#   mutate(case = factor(case, levels = unique(case)))

combined_bike <- combined %>%
  filter(mode == "bike")

# plot tt per dist group bike
avg_cycling_speed_per_road_type_plot <- ggplot(combined_bike, aes(x = dist_group, y = mean_tt_min, fill = case)) +
  geom_col(
    data = combined_bike,
    position = position_dodge(width = 0.8), width = 0.7
  ) +
  # geom_col(
  #   data = subset(combined_bike, case == "All agents"),
  #   alpha = 0.4, width = 0.95, show.legend = TRUE
  # ) +
  scale_fill_okabe_ito(order = c(1,2,3,4,5,6,7)) +
  scale_y_continuous(
    breaks = seq(0, max(combined_bike$mean_tt_min, na.rm = TRUE), by = 50)
  ) +
  labs(x = "distance group [km]", y = "mean travel time [min]") +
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
avg_cycling_speed_per_road_type_plot
ggsave("tt_per_dist_group_bike_plot.pdf", avg_cycling_speed_per_road_type_plot, dpi = 500, w = 9, h = 9)

combined_car <- combined %>%
  filter(mode == "car")

# plot tt per dist group car
tt_per_dist_group_car_plot <- ggplot(combined_car, aes(x = dist_group, y = mean_tt_min, fill = case)) +
  geom_col(
    data = combined_car,
    position = position_dodge(width = 0.8), width = 0.7
  ) +
  # geom_col(
  #   data = subset(combined_bike, case == "All agents"),
  #   alpha = 0.4, width = 0.95, show.legend = TRUE
  # ) +
  scale_fill_okabe_ito(order = c(1,2,3,4,5,6,7)) +
  scale_y_continuous(
    breaks = seq(0, max(combined_car$mean_tt_min, na.rm = TRUE), by = 25)
  ) +
  labs(x = "distance group [km]", y = "mean travel time [min]") +
  theme_minimal() +
  theme(
    plot.title = element_text(hjust = 0.5, size = 20),
    axis.title = element_text(size = 26),
    axis.text = element_text(size = 25),
    axis.text.x = element_text(angle = 90, vjust = 0.5, hjust = 1),
    legend.title = element_text(size = 20),
    legend.text = element_text(size = 19),
    plot.margin = margin(5, 5, 5, 5),
    legend.position = "none"
  )
tt_per_dist_group_car_plot
ggsave("tt_per_dist_group_car_plot.pdf", tt_per_dist_group_car_plot, dpi = 500, w = 9, h = 9)

############################################ dist group distr per case plot ##################################################

# read data
modal_dist_groups_base <- read_csv(file="D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-base-case-ctd-no-routes/analysis/population/mode_share_per_dist.csv") %>%
  mutate(case = "network routes\n + teleported")
modal_dist_groups_teleported <- read_csv(file="D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-teleported-no-routes-speed-2.98/analysis/population/mode_share_per_dist.csv") %>%
  mutate(case = "fully teleported")
modal_dist_groups_qsim0.0 <- read_csv(file="D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.0/analysis/population/mode_share_per_dist.csv") %>%
  mutate(case = "qsim0.0")
modal_dist_groups_qsim0.01 <- read_csv(file="D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.01/analysis/population/mode_share_per_dist.csv") %>%
  mutate(case = "qsim0.01")
modal_dist_groups_qsim0.1 <- read_csv(file="D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.1/analysis/population/mode_share_per_dist.csv") %>%
  mutate(case = "qsim0.1")
modal_dist_groups_qsim0.2 <- read_csv(file="D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.2/analysis/population/mode_share_per_dist.csv") %>%
  mutate(case = "qsim0.2")
modal_dist_groups_qsim0.3 <- read_csv(file="D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.3/analysis/population/mode_share_per_dist.csv") %>%
  mutate(case = "qsim0.3")
modal_dist_groups_ref <- read_csv(file="D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-base-case-ctd-no-routes/analysis/resources/mode_share_per_dist_ref.csv") %>%
  mutate(case = "reference")

dist_levels_modal <- c(
  "0 - 1000",
  "1000 - 2000",
  "2000 - 5000",
  "5000 - 10000",
  "10000 - 20000",
  "20000+"
)

# Combine datasets
combined_modal <- bind_rows(modal_dist_groups_teleported, modal_dist_groups_base, modal_dist_groups_qsim0.0, modal_dist_groups_qsim0.01, modal_dist_groups_qsim0.1, modal_dist_groups_qsim0.2, modal_dist_groups_qsim0.3, modal_dist_groups_ref) %>%
  mutate(dist_group = factor(dist_group, levels = dist_levels_modal)) %>%
  mutate(case = factor(case, levels = unique(case))) %>%
  mutate(
    dist_group = recode(
      dist_group,
      "0 - 1000" = "0 - 0.99",
      "1000 - 2000" = "1.0 - 1.99",
      "2000 - 5000" = "2.0 - 4.99",
      "5000 - 10000" = "5.0 - 9.99",
      "10000 - 20000" = "10.0 - 20.0",
      "20000+" = "> 20.0"
    )
  ) %>% 
  select(-mean_dist)

combined_modal_bike <- combined_modal %>%
  filter(main_mode == "bike")

# plot modal distances bike
modal_dist_group_bike_plot <- ggplot(combined_modal_bike, aes(x = dist_group, y = share, fill = case)) +
  geom_col(
    data = combined_modal_bike,
    position = position_dodge(width = 0.8), width = 0.7
  ) +
  # geom_col(
  #   data = subset(combined_modal_bike, case == "All agents"),
  #   alpha = 0.4, width = 0.95, show.legend = TRUE
  # ) +
  scale_fill_okabe_ito(order = c(1,2,3,4,5,6,7,8)) +
  # scale_y_continuous(
  #   breaks = seq(0, max(combined_modal_bike$share, na.rm = TRUE), by = 0.5)
  # ) +
  labs(x = "distance group [km]", y = "share") +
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
modal_dist_group_bike_plot
ggsave("modal_dist_group_bike_plot.pdf", modal_dist_group_bike_plot, dpi = 500, w = 9, h = 9)

combined_modal_car <- combined_modal %>%
  filter(main_mode == "car")

# plot modal distances car
modal_dist_group_car_plot <- ggplot(combined_modal_car, aes(x = dist_group, y = share, fill = case)) +
  geom_col(
    data = combined_modal_car,
    position = position_dodge(width = 0.8), width = 0.7
  ) +
  # geom_col(
  #   data = subset(combined_modal_car, case == "All agents"),
  #   alpha = 0.4, width = 0.95, show.legend = TRUE
  # ) +
  scale_fill_okabe_ito(order = c(1,2,3,4,5,6,7,8)) +
  # scale_y_continuous(
  #   breaks = seq(0, max(combined_modal_car$share, na.rm = TRUE), by = 0.5)
  # ) +
  labs(x = "distance group [km]", y = "share") +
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
modal_dist_group_car_plot
ggsave("modal_dist_group_car_plot.pdf", modal_dist_group_car_plot, dpi = 500, w = 9, h = 9)

############################################ bicycle speed elasticities plot ##################################################

# read data
elasticities_share <- read_csv(file="D:/runs-svn/matsim-berlin/v6.4_bike_network_study/bicycle_speed_elasticity/summary_overall_bicycle_speed_elasticities.csv") %>%
  transmute(
    run = policy_case,
    `speed factor` = policy_speed_factor,
    `bike speed [km/h]` = policy_bike_speed_kmh,
    `bike trips` = bike_trips_Policy,
    `bike trips base` = bike_trips_Base,
    elasticity = as.numeric(elasticity)
  ) %>%
  mutate(
    case = case_when(
      str_detect(run, "speed-2.98") ~ "fully teleported",
      str_detect(run, "base-case-ctd") ~ "network routes\n + teleported",
      str_detect(run, "bike-teleported") ~ "fully teleported",
      str_detect(run, "qsim") ~ paste0("qsim", str_extract(run, "(?<=pce-)[0-9.]+")),
      TRUE ~ "Other"
    )
  ) %>%
  mutate(case = factor(
    case,
    levels = c(
      "fully teleported",
      "network routes\n + teleported",
      sort(unique(case[str_detect(case, "^qsim")]), method = "radix"),
      setdiff(
        unique(case),
        c(
          "fully teleported",
          "network routes\n + teleported",
          unique(case[str_detect(case, "^qsim")])
        )
      )
    )
  ))

# elasticities_share_base_no_routes <- read_csv(file="D:/runs-svn/matsim-berlin/v6.4_bike_network_study/bike_speed_elasticities_share_bike_network_paper_with_base_no_routes.csv") %>%
#   mutate(
#     elasticity = elasticity %>%
#       na_if("#DIV/0!") %>%
#       replace_na("0")
#   ) %>%
#   mutate(elasticity = as.numeric(elasticity)) %>%
#   mutate(
#     case = case_when(
#       str_detect(run, "base-case-ctd") ~ "base",
#       str_detect(run, "bike-teleported") ~ "teleported",
#       str_detect(run, "bike-in-qsim") ~ paste0("qsim", str_extract(run, "(?<=pce-)[0-9.]+")),
#       TRUE ~ "Other"
#     )
#   ) %>%
#   mutate(case = factor(case, levels = unique(case))) %>%
#   filter(`speed factor`!=0.95) %>%
#   filter(`speed factor`!=1.05)


# elasticities_share_same_jar <- read_csv(file="C:/Users/Simon/Desktop/wd/2026-10-19/bike_speed_elasticities_share_bike_network_paper_additional_teleported_runs_same_jar.csv") %>%
#   mutate(
#     elasticity = elasticity %>%
#       na_if("#DIV/0!") %>%
#       replace_na("0")
#   ) %>%
#   mutate(elasticity = as.numeric(elasticity)) %>%
#   mutate(
#     case = case_when(
#       str_detect(run, "base-case-ctd") ~ "base",
#       str_detect(run, "bike-teleported") ~ "teleported",
#       str_detect(run, "bike-in-qsim") ~ paste0("qsim", str_extract(run, "(?<=pce-)[0-9.]+")),
#       TRUE ~ "Other"
#     )
#   ) %>%
#   mutate(case = factor(case, levels = unique(case)))

elasticities_no_0 <- elasticities_share %>%
  filter(elasticity != 0)

# Keep the case-to-color mapping stable when plots use filtered subsets.
elasticity_case_levels <- levels(elasticities_share$case)

# elasticities_base_no_routes_no_0 <- elasticities_share_base_no_routes %>%
#   filter(elasticity != 0)

elasticities_teleported <- elasticities_share %>% 
  filter(str_detect(case, "fully teleported"))

shares_plot <- ggplot(
  elasticities_teleported,
  aes(
    x = `speed factor`,
    y = `bike trips`,
    color = case
  )
)+
  geom_line(linewidth = 2) +
  geom_point(size = 3)
shares_plot

# shares_plot_same_jar <- ggplot(
#   elasticities_share_same_jar,
#   aes(
#     x = `speed factor`,
#     y = `bike share`,
#     color = case
#   )
# )+
#   geom_line(linewidth = 2) +
#   geom_point(size = 3)
# shares_plot_same_jar

elasticities_plot <- ggplot(
  elasticities_no_0,
  aes(
    x = `bike speed [km/h]`,
    y = elasticity,
    color = case,
    group = case
  )
) +
  # geom_vline(
  #   xintercept = 10.3,
  #   linetype = "longdash",
  #   linewidth = 1
  # ) +
  geom_vline(
    xintercept = 10.7,
    linetype = "dashed",
    linewidth = 1
  ) +
  geom_line(linewidth = 1) +
  geom_point(size = 3) +
  scale_color_okabe_ito(
    order = c(1, 2, 3, 4, 5, 6, 7, 8),
    limits = elasticity_case_levels,
    drop = FALSE
  ) +
  labs(
    x = "bicycle speed [km/h]",
    y = "bicycle speed elasticity"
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

elasticities_plot

elasticities_gt_1.1_only <- elasticities_no_0 %>%
  filter(`speed factor`>=1.1)

elasticities_gt_1.1_plot <- ggplot(
  elasticities_gt_1.1_only,
  aes(
    x = `bike speed [km/h]`,
    y = elasticity,
    color = case,
    group = case
  )
) +
  # geom_vline(
  #   xintercept = 10.7,
  #   linetype = "dashed",
  #   linewidth = 1
  # ) +
  geom_line(linewidth = 1) +
  geom_point(size = 3) +
  scale_color_okabe_ito(
    order = c(1, 2, 3, 4, 5, 6, 7, 8),
    limits = elasticity_case_levels,
    drop = FALSE
  ) +
  labs(
    x = "bicycle speed [km/h]",
    y = "bicycle speed elasticity"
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

elasticities_gt_1.1_plot

ggsave("bicycle_speed_elasticities_plot.pdf", elasticities_plot, dpi = 500, w = 9, h = 9)
ggsave("bicycle_speed_elasticities_gt_1.1_only_plot.pdf", elasticities_gt_1.1_plot, dpi = 500, w = 9, h = 9)
# ggsave("bicycle_speed_elasticities_plot_additional_teleported_runs.pdf", elasticities_plot, dpi = 500, w = 9, h = 9)

############################################ bicycle speed elasticities by distance bin ##################################################

elasticities_by_distance_bin <- read_csv(file="D:/runs-svn/matsim-berlin/v6.4_bike_network_study/bicycle_speed_elasticity/summary_bicycle_speed_elasticity_by_distance_bin.csv") %>%
  transmute(
    distance_bin,
    run = policy_case,
    speed_factor = policy_speed_factor,
    elasticity = as.numeric(elasticity)
  ) %>%
  mutate(
    case = case_when(
      str_detect(run, "speed-2.98") ~ "fully teleported",
      str_detect(run, "base-case-ctd") ~ "network routes\n + teleported",
      str_detect(run, "bike-teleported") ~ "fully teleported",
      str_detect(run, "qsim") ~ paste0("qsim", str_extract(run, "(?<=pce-)[0-9.]+")),
      TRUE ~ "Other"
    ),
    distance_bin = factor(
      distance_bin,
      levels = c("0-1 km", "1-2 km", "2-5 km", "5-10 km", "10-20 km", "20+ km")
    ),
    case = factor(case, levels = elasticity_case_levels)
  )

elasticities_by_distance_bin_gt_1 <- elasticities_by_distance_bin %>%
  filter(speed_factor > 1)

elasticities_by_distance_bin_plot <- ggplot(
  elasticities_by_distance_bin_gt_1,
  aes(x = distance_bin, y = elasticity, fill = case)
) +
  geom_col(position = position_dodge(width = 0.8), width = 0.7) +
  facet_wrap(~ factor(speed_factor), labeller = label_both) +
  scale_fill_okabe_ito(
    order = c(1, 2, 3, 4, 5, 6, 7, 8),
    limits = elasticity_case_levels,
    drop = FALSE
  ) +
  labs(
    x = "distance bin",
    y = "bicycle speed elasticity"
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

elasticities_by_distance_bin_plot
ggsave("bicycle_speed_elasticities_by_distance_bin_plot.pdf", elasticities_by_distance_bin_plot, dpi = 500, w = 9, h = 9)

elasticities_by_distance_bin_qsim0.2 <- elasticities_by_distance_bin %>%
  filter(case == "qsim0.2", speed_factor > 1)

elasticities_by_distance_bin_qsim0.2_plot <- ggplot(
  elasticities_by_distance_bin_qsim0.2,
  aes(x = distance_bin, y = elasticity, fill = factor(speed_factor))
) +
  geom_col(position = position_dodge(width = 0.8), width = 0.7) +
  scale_fill_okabe_ito(order = c(1, 2, 3, 4, 5, 6, 7, 8, 9, 10)) +
  labs(
    x = "distance bin",
    y = "bicycle speed elasticity",
    fill = "speed factor"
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

elasticities_by_distance_bin_qsim0.2_plot
ggsave("bicycle_speed_elasticities_by_distance_bin_qsim0.2_plot.pdf", elasticities_by_distance_bin_qsim0.2_plot, dpi = 500, w = 9, h = 9)

############################################ avg bicycle network speed per link type ##################################################
avg_speed_per_road_type_qsim0.0 <- read_csv(file="D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.0/analysis/traffic/traffic_stats_by_road_type_daily_bike.csv") %>%
  mutate(case = "qsim0.0") %>% 
  rename(avg_speed_m_s = 'Avg. Speed [m/s]',
         avg_speed_km_h = 'Avg. Speed [km/h]',
         road_type = 'Road Type')
avg_speed_per_road_type_qsim0.01 <- read_csv(file="D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.01/analysis/traffic/traffic_stats_by_road_type_daily_bike.csv") %>%
  mutate(case = "qsim0.01") %>% 
  rename(avg_speed_m_s = 'Avg. Speed [m/s]',
         avg_speed_km_h = 'Avg. Speed [km/h]',
         road_type = 'Road Type')
avg_speed_per_road_type_qsim0.1 <- read_csv(file="D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.1/analysis/traffic/traffic_stats_by_road_type_daily_bike.csv") %>%
  mutate(case = "qsim0.1") %>% 
  rename(avg_speed_m_s = 'Avg. Speed [m/s]',
         avg_speed_km_h = 'Avg. Speed [km/h]',
         road_type = 'Road Type')
avg_speed_per_road_type_qsim0.2 <- read_csv(file="D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.2/analysis/traffic/traffic_stats_by_road_type_daily_bike.csv") %>%
  mutate(case = "qsim0.2") %>% 
  rename(avg_speed_m_s = 'Avg. Speed [m/s]',
         avg_speed_km_h = 'Avg. Speed [km/h]',
         road_type = 'Road Type')
avg_speed_per_road_type_qsim0.3 <- read_csv(file="D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.3/analysis/traffic/traffic_stats_by_road_type_daily_bike.csv") %>%
  mutate(case = "qsim0.3") %>% 
  rename(avg_speed_m_s = 'Avg. Speed [m/s]',
         avg_speed_km_h = 'Avg. Speed [km/h]',
         road_type = 'Road Type')

road_type_levels <- c(
  "primary",
  "primary_link",
  "secondary",
  "secondary_link",
  "tertiary",
  "residential",
  "living_street",
  "service",
  "path",
  "cycleway",
  "unclassified",
  "all"
)

combined_avg_speed_per_road_type <- bind_rows(avg_speed_per_road_type_qsim0.0, avg_speed_per_road_type_qsim0.01, avg_speed_per_road_type_qsim0.1, avg_speed_per_road_type_qsim0.2, avg_speed_per_road_type_qsim0.3) %>%
  mutate(road_type = factor(road_type, levels = road_type_levels)) %>%
  mutate(case = factor(case, levels = unique(case)))
  #   %>%
  # mutate(avg_speed_km_h = round(avg_speed_m_s * 3.6, digits=2))

avg_cycling_speed_per_road_type_plot <- ggplot(combined_avg_speed_per_road_type, aes(x = road_type, y = avg_speed_km_h, fill = case)) +
  geom_col(
    data = combined_avg_speed_per_road_type,
    position = position_dodge(width = 0.8), width = 0.7
  ) +
  scale_fill_okabe_ito(order = c(3,4,5,6,7)) +
  scale_y_continuous(
    # limits = c(5, 11),
    breaks = seq(5, max(combined_avg_speed_per_road_type$avg_speed_km_h, na.rm = TRUE), by = 1)
  ) +
  coord_cartesian(ylim = c(7, 11)) +
  labs(x = "road type", y = "avg. cycling speed [km/h]") +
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
avg_cycling_speed_per_road_type_plot
ggsave("avg_cycling_speed_per_road_type_plot.pdf", avg_cycling_speed_per_road_type_plot, dpi = 500, w = 9, h = 9)

avg_cycling_speed_primary <- combined_avg_speed_per_road_type %>% 
  filter(road_type=="primary")
avg_cycling_speed_secondary <- combined_avg_speed_per_road_type %>% 
  filter(road_type=="secondary")
avg_cycling_speed_tertiary <- combined_avg_speed_per_road_type %>% 
  filter(road_type=="tertiary")

############################################ counts vs matsim bike volumes ##################################################
# read data
count_data <- read_csv(file="D:/runs-svn/matsim-berlin/v6.4_bike_network_study/dtv_typical_weekday_bicycle_counts_2018_wgs84.csv")

volumes_qsim0.0 <- read_csv(file="D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.0/analysis/traffic/traffic_stats_by_link_daily_bike.csv")
volumes_qsim0.01 <- read_csv(file="D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.01/analysis/traffic/traffic_stats_by_link_daily_bike.csv") 
volumes_qsim0.1 <- read_csv(file="D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.1/analysis/traffic/traffic_stats_by_link_daily_bike.csv") 
volumes_qsim0.2 <- read_csv(file="D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.2/analysis/traffic/traffic_stats_by_link_daily_bike.csv") 
volumes_qsim0.3 <- read_csv(file="D:/runs-svn/matsim-berlin/v6.4_bike_network_study/output-berlin-v6.4-3pct-bike-in-qsim-pce-0.3/analysis/traffic/traffic_stats_by_link_daily_bike.csv") 

get_bike_volumes <- function(count_data, volumes, case) {
  volume_col <- case
  
  count_data %>%
    rowwise() %>%
    mutate( !!volume_col := sum(
      volumes$vol_bike[
        volumes$link_id %in% unlist(strsplit(links, ";\\s*"))
      ], na.rm = TRUE
    )
    ) %>%
    ungroup()
  }

count_data <- get_bike_volumes(count_data, volumes_qsim0.0, "qsim0.0")
count_data <- get_bike_volumes(count_data, volumes_qsim0.01, "qsim0.01")
count_data <- get_bike_volumes(count_data, volumes_qsim0.1, "qsim0.1")
count_data <- get_bike_volumes(count_data, volumes_qsim0.2, "qsim0.2")
count_data <- get_bike_volumes(count_data, volumes_qsim0.3, "qsim0.3")

count_data <- count_data %>% 
  mutate(ratio_0.0 = dtv_2018 / qsim0.0,
         ratio_0.01 = dtv_2018 / qsim0.01,
         ratio_0.1 = dtv_2018 / qsim0.1,
         ratio_0.2 = dtv_2018 / qsim0.2,
         ratio_0.3 = dtv_2018 / qsim0.3)

filtered <- count_data %>% 
  filter(abs(ratio_0.0 - ratio_0.01) >= 0.5) 

qsim0.0_less_volume_than_qsim0.3 <- count_data %>% 
  filter(qsim0.0 < qsim0.3)

head(count_data)
  
count_plot_data <- count_data %>%
  select(station, dtv_2018, starts_with("qsim"), highway_types) %>% 
  pivot_longer(
    cols = starts_with("qsim"),
    names_to = "case",
    values_to = "simulation"
  )

counts_plot <- ggplot(count_plot_data,
                      aes(x = dtv_2018,
                          y = simulation,
                          color = case,
                          group = case)) +
  geom_abline(slope = 1, intercept = 0, size=1) +
  geom_point(size = 3) +
  scale_x_continuous(limits = c(0, 16000)) +
  scale_y_continuous(limits = c(0, 16000)) +
  scale_color_okabe_ito(order = c(3, 4, 5, 6, 7)) +
  labs(
    x = "bicycle count dtv 2018",
    y = "simulation"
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

counts_plot
ggsave("bicycle_counts_to_volumes_plot.pdf", counts_plot, dpi = 500, w = 9, h = 9)

count_highway_types <- c("primary", "secondary", "tertiary", "cycleway", "path", "residential")

counts_secondary_qsim0.0 <- count_plot_data %>% 
  filter(str_detect(highway_types, "secondary")) %>% 
  filter(case=="qsim0.0") %>% 
  mutate(diff = simulation - dtv_2018)
  

for (type in count_highway_types) {
  count_plot_data_type <- count_plot_data %>%
    filter(str_detect(highway_types, type))

  counts_plot_type <- ggplot(count_plot_data_type,
                                aes(x = dtv_2018,
                                    y = simulation,
                                    color = case,
                                    group = case)) +
    geom_abline(slope = 1, intercept = 0, size=1) +
    geom_point(size = 3) +
    scale_x_continuous(limits = c(0, 16000)) +
    scale_y_continuous(limits = c(0, 16000)) +
    scale_color_okabe_ito(order = c(3, 4, 5, 6, 7)) +
    labs(
      # title = paste0(type, ", n=", n_distinct(count_plot_data_type$station)),
      x = "bicycle count dtv 2018",
      y = "simulation"
    ) +
    theme_minimal() +
    theme(
      plot.title = element_text(hjust = 0.5, size = 20),
      axis.title = element_text(size = 21),
      axis.text = element_text(size = 20),
      axis.text.x = element_text(angle = 90, vjust = 0.5, hjust = 1),
      legend.title = element_text(size = 20),
      legend.text = element_text(size = 19),
      plot.margin = margin(5, 5, 5, 5))
  
  print(paste(type, ": n=", n_distinct(count_plot_data_type$station)))

  print(counts_plot_type)
  ggsave(paste0("bicycle_counts_to_volumes_plot_", type, ".pdf"), counts_plot_type, dpi = 500, w = 9, h = 9)
}


counts_performance <- count_plot_data %>%
  group_by(case) %>%
  summarise(
    MAE = mean(abs(simulation - dtv_2018), na.rm = TRUE),
    NMAE = mean(
      abs(simulation - dtv_2018),
      na.rm = TRUE
    ) / mean(
      dtv_2018,
      na.rm = TRUE
    ),
    RMSE = sqrt(
      mean((simulation - dtv_2018)^2, na.rm = TRUE)
    ),
    MBE = mean(
      simulation - dtv_2018,
      na.rm = TRUE
    ),
    MAPE = mean(
      abs((simulation - dtv_2018) / dtv_2018),
      na.rm = TRUE
    ),
    SQV = mean(
      1 / (1 + sqrt((simulation - dtv_2018)^2 / (10000 * dtv_2018))),
      na.rm = TRUE
      ),
    GEH = mean(
      sqrt(2 * (simulation - dtv_2018)^2 / (simulation + dtv_2018)),
      na.rm = TRUE
      ),
    .groups = "drop"
  )

write.csv(counts_performance, file="error_measure_bicycle_counts_sim.csv", quote=FALSE, row.names=FALSE)
