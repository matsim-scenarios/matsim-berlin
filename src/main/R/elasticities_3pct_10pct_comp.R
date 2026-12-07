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
