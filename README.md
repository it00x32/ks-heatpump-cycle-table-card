<p align="center">
  <img src="assets/icon.png" alt="Heat Pump Cycle Table Logo" width="128" />
</p>

# Heat Pump Cycle Table (Kiosk Satellite Plugin)

Native dashboard card plugin for [Kiosk Satellite](https://github.com/jxlarrea/kiosk-satellite) — a rewrite of the Lovelace custom card [ha-heatpump-cycle-table-card](https://github.com/it00x32/ha-heatpump-cycle-table-card) designed to work natively without WebView overhead.

Displays a configurable N-day (1–31 days) summary table of heat pump compressor starts (**Gesamt**, **Heizen**, **Warmwasser**) and average outdoor temperature using Home Assistant's built-in long-term recorder statistics (`recorder/statistics_during_period`), paired with live entity updates for today's row, the KPI bar, and the operating mode pill.

## Features

- **Native Flutter rendering**: Draws directly inside Kiosk Satellite's native dashboards using skin-aware colors and typography.
- **No SQL or template sensors required**: Queries Home Assistant's `recorder/statistics_during_period` (`period: "day"`, `types: ["change", "mean"]`) over the shared WebSocket connection.
- **Live today updates**: Reads `starts_today_entity`, `heating_starts_today_entity`, `dhw_starts_today_entity`, `mode_entity`, `avg_duration_24h_entity`, and `avg_duration_7d_entity` directly in the template for instant updates without waiting for a poll.
- **1-entity device auto-discovery**: Because Kiosk Satellite card settings don't include a device picker, pick just **one** sensor from your Heat Pump Cycle Counter device (e.g. `starts_total_entity`) and the plugin automatically discovers the remaining sibling sensors via Home Assistant (`device_entities(device_id(...))`). Any entity you set explicitly always overrides the auto-detected one.
- **Multiple cards supported**: Each card instance on a dashboard gets its own aggregated dataset keyed by its configured entities and day window.
- **Smart polling**: Automatically refreshes every 10 minutes only while a card is visible on screen, and immediately when a card becomes visible or its settings change.

## Data & Privacy

This plugin only communicates with the Home Assistant instance already configured in Kiosk Satellite via the host's `host.read` and `ha` capabilities. It sends no data to any third-party service.

## Settings

All settings are configured directly on the card in **Add card** / card settings:

| Setting | Type | Default | Description |
| --- | --- | --- | --- |
| `title` | text | `Wärmepumpe – Letzte 7 Tage` | Card heading |
| `days` | number | `7` | Past days to display (1–31, plus today) |
| `starts_total_entity` | entity (`sensor`) | — | Cumulative total starts (`total_increasing`) |
| `heating_starts_entity` | entity (`sensor`) | — | Cumulative heating starts |
| `dhw_starts_entity` | entity (`sensor`) | — | Cumulative DHW starts |
| `starts_today_entity` | entity (`sensor`) | — | Live starts today |
| `heating_starts_today_entity` | entity (`sensor`) | — | Live heating starts today |
| `dhw_starts_today_entity` | entity (`sensor`) | — | Live DHW starts today |
| `outdoor_temp_entity` | entity (`sensor`) | — | Optional outdoor temperature sensor (daily mean) |
| `mode_entity` | entity (`sensor`) | — | Operating mode sensor (badge in header) |
| `avg_duration_24h_entity` | entity (`sensor`) | — | Optional average cycle duration (24h) |
| `avg_duration_7d_entity` | entity (`sensor`) | — | Optional average cycle duration (7 days) |
| `show_summary_kpis` | switch | `true` | Show the KPI summary row |
| `show_average_row` | switch | `true` | Show the average/day row |

## Requirements

- Kiosk Satellite **2026.12.23** or newer
- Home Assistant with the [Heat Pump Cycle Counter](https://github.com/it00x32/ha-heatpump-cycle-counter) integration (or any `total_increasing` start counter sensors recorded in long-term statistics)

## Installation

### Community Plugins (Recommended)

Heat Pump Cycle Table is built for [Community Plugins](https://kiosksatellite.com/plugins/). Use the button below to open it in your Kiosk Satellite and install it.

[![Install in Kiosk Satellite](https://kiosksatellite.com/img/badges/plugin-add.svg)](https://kiosksatellite.com/redirect/plugin/?repository=it00x32/ks-heatpump-cycle-table-card)

Or search for `Heat Pump Cycle Table` in **Settings > Plugin Manager > Browse plugins** in Kiosk Satellite.

### Manual

1. Open **Settings > Plugin Manager** in Kiosk Satellite and turn on **Enable Plugins**.
2. Choose **Add plugin**, paste `https://github.com/it00x32/ks-heatpump-cycle-table-card` and choose **Preview**.
3. Review the plugin and choose **Trust and install**.

## License

[Apache-2.0](LICENSE)
