library(tidyverse)
library(ggokabeito)

# read data
elasticities_share_3pct <- read_csv(file="D:/runs-svn/matsim-berlin/v6.4_bike_network_study/bike_speed_elasticities_share_bike_network_paper.csv") %>%
  mutate(
    elasticity = elasticity %>%
      na_if("#DIV/0!") %>%
      replace_na("0")
  ) %>% 
  mutate(elasticity = as.numeric(elasticity)) %>% 
  mutate(
    case = case_when(
      str_detect(run, "speed-2.98") ~ "fully-teleported-speed-2.98",
      str_detect(run, "base-case-ctd") ~ "network routes\n + teleported",
      str_detect(run, "bike-teleported") ~ "fully teleported",
      str_detect(run, "bike-in-qsim") ~ paste0("qsim", str_extract(run, "(?<=pce-)[0-9.]+")),
      TRUE ~ "Other"
    )
  ) %>% 
  mutate(case = factor(case, levels = unique(case))) %>% 
  filter(`speed factor`!=0.95) %>% 
  filter(`speed factor`!=1.05)

elasticities_no_0_3pct <- elasticities_share_3pct %>%
  filter(elasticity != 0)

elasticities_teleported_3pct <- elasticities_share_3pct %>%
  filter(str_detect(case, "fully-teleported-speed-2.98"))

shares_plot_3pct <- ggplot(
  elasticities_teleported_3pct,
  aes(
    x = `speed factor`,
    y = `bike share`,
    color = case
  )
)+
  labs(title = "3pct") +
  geom_line(linewidth = 2) +
  geom_point(size = 3) +
  theme(plot.title = element_text(hjust = 0.5, size = 20))
shares_plot_3pct

elasticities_plot_3pct <- ggplot(
  elasticities_no_0_3pct,
  aes(
    x = `bike speed [km/h]`,
    y = elasticity,
    color = case,
    group = case
  )
) +
  geom_vline(
    xintercept = 10.7,
    linetype = "dashed",
    linewidth = 1
  ) +
  geom_line(linewidth = 1) +
  geom_point(size = 3) +
  scale_color_okabe_ito(order = c(1, 2, 3, 4, 5, 6, 7, 8)) +
  labs(
    x = "bicycle speed [km/h]",
    y = "bicycle speed elasticity",
    title = "3pct"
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

elasticities_plot_3pct

ggsave("bicycle_speed_elasticities_plot_3pct.pdf", elasticities_plot_3pct, dpi = 500, w = 9, h = 9)

elasticities_1.1_only_3pct <- elasticities_no_0_3pct %>%
  filter(`speed factor` == 1.1)

elasticities_1.1_plot_3pct <- ggplot(
  elasticities_1.1_only_3pct,
  aes(
    x = `bike speed [km/h]`,
    y = elasticity,
    fill = case,
    group = case
  )
) +
  geom_col(width = 0.8, position = position_dodge(width = 0.9)) +
  scale_fill_okabe_ito(
    order = c(1, 2, 3, 4, 5, 6, 7, 8),
    labels = function(labels) ifelse(
      labels == "fully-teleported-speed-2.98",
      "fully-teleported-\nspeed-2.98",
      labels
    )
  ) +
  labs(
    x = NULL,
    y = "bicycle speed elasticity",
    title = "3pct"
  ) +
  scale_x_continuous(breaks = NULL) +
  theme_minimal() +
  theme(
    plot.title = element_text(hjust = 0.5, size = 20),
    axis.title = element_text(size = 21),
    axis.text = element_text(size = 20),
    axis.text.x = element_blank(),
    axis.ticks.x = element_blank(),
    legend.title = element_text(size = 20),
    legend.text = element_text(size = 19),
    plot.margin = margin(5, 5, 5, 5)
  )

elasticities_1.1_plot_3pct
ggsave("bicycle_speed_elasticities_1.1_only_plot_3pct.pdf", elasticities_1.1_plot_3pct, dpi = 500, w = 9, h = 9)

################################################################# 3pct with bike asc -3-3 from here ##############################################################################################################################

# read data
elasticities_share_3pct_bike_asc_3_3 <- read_csv(file="D:/runs-svn/matsim-berlin/v6.4_bike_network_study/bike_speed_elasticities_share_bike_network_paper_w_bike_asc_-3-3.csv") %>%
  mutate(
    elasticity = elasticity %>%
      na_if("#DIV/0!") %>%
      replace_na("0")
  ) %>%
  mutate(elasticity = as.numeric(elasticity)) %>%
  mutate(
    case = case_when(
      str_detect(run, "speed-2.98") ~ "fully-teleported-speed-2.98",
      str_detect(run, "base-case-ctd") ~ "network routes\n + teleported",
      str_detect(run, "bike-teleported") ~ "fully teleported",
      str_detect(run, "bike-in-qsim") ~ paste0("qsim", str_extract(run, "(?<=pce-)[0-9.]+")),
      TRUE ~ "Other"
    )
  ) %>%
  mutate(case = factor(case, levels = unique(case))) %>%
  filter(`speed factor`!=0.95) %>%
  filter(`speed factor`!=1.05)

elasticities_no_0_3pct_bike_asc_3_3 <- elasticities_share_3pct_bike_asc_3_3 %>%
  filter(elasticity != 0)

selasticities_teleported_3pct_bike_asc_3_3 <- elasticities_share_3pct_bike_asc_3_3 %>%
  filter(str_detect(case, "fully-teleported-speed-2.98"))

shares_plot_3pct_bike_asc_3_3 <- ggplot(
  selasticities_teleported_3pct_bike_asc_3_3,
  aes(
    x = `speed factor`,
    y = `bike share`,
    color = case
  )
)+
  labs(title = "3pct") +
  geom_line(linewidth = 2) +
  geom_point(size = 3) +
  theme(plot.title = element_text(hjust = 0.5, size = 20))
shares_plot_3pct_bike_asc_3_3

elasticities_plot_3pct_bike_asc_3_3 <- ggplot(
  elasticities_no_0_3pct_bike_asc_3_3,
  aes(
    x = `bike speed [km/h]`,
    y = elasticity,
    color = case,
    group = case
  )
) +
  geom_vline(
    xintercept = 10.7,
    linetype = "dashed",
    linewidth = 1
  ) +
  geom_line(linewidth = 1) +
  geom_point(size = 3) +
  scale_color_okabe_ito(order = c(1, 2, 3, 4, 5, 6, 7, 8)) +
  labs(
    x = "bicycle speed [km/h]",
    y = "bicycle speed elasticity",
    title = "3pct bike asc -3-3"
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

elasticities_plot_3pct_bike_asc_3_3

ggsave("bicycle_speed_elasticities_plot_3pct_bike_asc_3_3.pdf", elasticities_plot_3pct_bike_asc_3_3, dpi = 500, w = 9, h = 9)

elasticities_1.1_only_3pct_bike_asc_3_3 <- elasticities_no_0_3pct_bike_asc_3_3 %>%
  filter(`speed factor` == 1.1)

elasticities_1.1_plot_3pct_bike_asc_3_3 <- ggplot(
  elasticities_1.1_only_3pct_bike_asc_3_3,
  aes(
    x = `bike speed [km/h]`,
    y = elasticity,
    fill = case,
    group = case
  )
) +
  geom_col(width = 0.8, position = position_dodge(width = 0.9)) +
  scale_fill_okabe_ito(
    order = c(1, 2, 3, 4, 5, 6, 7, 8),
    labels = function(labels) ifelse(
      labels == "fully-teleported-speed-2.98",
      "fully-teleported-\nspeed-2.98",
      labels
    )
  ) +
  labs(
    x = NULL,
    y = "bicycle speed elasticity",
    title = "3pct"
  ) +
  scale_x_continuous(breaks = NULL) +
  theme_minimal() +
  theme(
    plot.title = element_text(hjust = 0.5, size = 20),
    axis.title = element_text(size = 21),
    axis.text = element_text(size = 20),
    axis.text.x = element_blank(),
    axis.ticks.x = element_blank(),
    legend.title = element_text(size = 20),
    legend.text = element_text(size = 19),
    plot.margin = margin(5, 5, 5, 5)
  )

elasticities_1.1_plot_3pct_bike_asc_3_3
ggsave("bicycle_speed_elasticities_1.1_only_plot_3pct_bike_asc_3_3.pdf", elasticities_1.1_plot_3pct_bike_asc_3_3, dpi = 500, w = 9, h = 9)

################################################################# 10pct from here ##############################################################################################################################

elasticities_share_10pct <- read_csv(file="D:/runs-svn/matsim-berlin/v6.4_bike_network_study/bike_speed_elasticities_share_bike_network_paper_10pct.csv") %>%
  mutate(
    elasticity = elasticity %>%
      na_if("#DIV/0!") %>%
      replace_na("0")
  ) %>%
  mutate(elasticity = as.numeric(elasticity)) %>%
  mutate(
    case = case_when(
      str_detect(run, "speed-2.98") ~ "fully-teleported-speed-2.98",
      str_detect(run, "base-case-ctd") ~ "network routes\n + teleported",
      str_detect(run, "bike-teleported") ~ "fully teleported",
      str_detect(run, "bike-in-qsim") ~ paste0("qsim", str_extract(run, "(?<=pce-)[0-9.]+")),
      TRUE ~ "Other"
    )
  ) %>%
  mutate(case = factor(case, levels = unique(case))) %>%
  filter(`speed factor`!=0.95) %>%
  filter(`speed factor`!=1.05)

elasticities_no_0_10pct <- elasticities_share_10pct %>%
  filter(elasticity != 0)

elasticities_teleported_10pct <- elasticities_share_10pct %>%
  filter(str_detect(case, "fully-teleported-speed-2.98"))

shares_plot_10pct <- ggplot(
  elasticities_teleported_10pct,
  aes(
    x = `speed factor`,
    y = `bike share`,
    color = case
  )
)+
  labs(title = "10pct") +
  geom_line(linewidth = 2) +
  geom_point(size = 3) +
  theme(plot.title = element_text(hjust = 0.5, size = 20))
shares_plot_10pct

elasticities_plot_10pct <- ggplot(
  elasticities_no_0_10pct,
  aes(
    x = `bike speed [km/h]`,
    y = elasticity,
    color = case,
    group = case
  )
) +
  geom_vline(
    xintercept = 10.7,
    linetype = "dashed",
    linewidth = 1
  ) +
  geom_line(linewidth = 1) +
  geom_point(size = 3) +
  scale_color_okabe_ito(order = c(1, 2, 3, 4, 5, 6, 7, 8)) +
  labs(
    x = "bicycle speed [km/h]",
    y = "bicycle speed elasticity",
    title = "10pct"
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

elasticities_plot_10pct
ggsave("bicycle_speed_elasticities_plot_10pct.pdf", elasticities_plot_10pct, dpi = 500, w = 9, h = 9)

elasticities_1.1_only_10pct <- elasticities_no_0_10pct %>%
  filter(`speed factor` == 1.1)

elasticities_1.1_plot_10pct <- ggplot(
  elasticities_1.1_only_10pct,
  aes(
    x = `bike speed [km/h]`,
    y = elasticity,
    fill = case,
    group = case
  )
) +
  geom_col(width = 0.8, position = position_dodge(width = 0.9)) +
  scale_fill_okabe_ito(
    order = c(1, 2, 3, 4, 5, 6, 7, 8),
    labels = function(labels) ifelse(
      labels == "fully-teleported-speed-2.98",
      "fully-teleported-\nspeed-2.98",
      labels
    )
  ) +
  labs(
    x = NULL,
    y = "bicycle speed elasticity",
    title = "10pct"
  ) +
  scale_x_continuous(breaks = NULL) +
  theme_minimal() +
  theme(
    plot.title = element_text(hjust = 0.5, size = 20),
    axis.title = element_text(size = 21),
    axis.text = element_text(size = 20),
    axis.text.x = element_blank(),
    axis.ticks.x = element_blank(),
    legend.title = element_text(size = 20),
    legend.text = element_text(size = 19),
    plot.margin = margin(5, 5, 5, 5)
  )

elasticities_1.1_plot_10pct
ggsave("bicycle_speed_elasticities_1.1_only_plot_10pct.pdf", elasticities_1.1_plot_10pct, dpi = 500, w = 9, h = 9)

elasticities_1.1_comparison <- bind_rows(
  elasticities_1.1_only_3pct %>% mutate(dataset = "3pct"),
  elasticities_1.1_only_10pct %>% mutate(dataset = "10pct"),
  elasticities_1.1_only_3pct_bike_asc_3_3 %>% mutate(dataset = "3pct_bike_asc_3_3"),
) %>%
  mutate(dataset = factor(dataset, levels = c("3pct", "10pct", "3pct_bike_asc_3_3")))

elasticities_1.1_comparison_plot <- ggplot(
  elasticities_1.1_comparison,
  aes(
    x = dataset,
    y = elasticity,
    fill = case,
    group = interaction(dataset, case)
  )
) +
  geom_col(width = 0.8, position = position_dodge(width = 0.9)) +
  scale_fill_okabe_ito(
    order = c(1, 2, 3, 4, 5, 6, 7, 8),
    labels = function(labels) ifelse(
      labels == "fully-teleported-speed-2.98",
      "fully-teleported-\nspeed-2.98",
      labels
    )
  ) +
  labs(
    x = NULL,
    y = "bicycle speed elasticity",
    title = "1.1 speed factor elasticity comparison"
  ) +
  theme_minimal() +
  theme(
    plot.title = element_text(hjust = 0.5, size = 20),
    axis.title = element_text(size = 21),
    axis.text = element_text(size = 20),
    legend.title = element_text(size = 20),
    legend.text = element_text(size = 19),
    plot.margin = margin(5, 5, 5, 5)
  )

elasticities_1.1_comparison_plot
ggsave("bicycle_speed_elasticities_1.1_comparison_3pct_10pct.pdf", elasticities_1.1_comparison_plot, dpi = 500, w = 9, h = 9)
