// SPDX-License-Identifier: Apache-2.0
package de.it00x32.heatpump;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import me.jxl.kiosk.plugins.KioskPlugin;
import me.jxl.kiosk.plugins.PluginHost;

/**
 * Kiosk Satellite native dashboard plugin for Heat Pump Cycle Table Card.
 * Reads placed card configurations via {@code getCardSettings}, optionally
 * auto-discovers sibling heatpump_cycle_counter entities from the same Home
 * Assistant device via a short-lived {@code render_template} subscription,
 * fetches daily recorder statistics via {@code recorder/statistics_during_period},
 * and publishes aggregated tables under card data key {@code tables}.
 */
public final class HeatPumpCycleTablePlugin implements KioskPlugin {
    private static final String CARD_KEY = "cycle-table";
    private static final String DATA_KEY = "tables";
    private static final String RESOLVE_PREFIX = "resolve_";
    private static final long REFRESH_INTERVAL_MINUTES = 10L;

    private PluginHost host;
    private ScheduledExecutorService scheduler;
    private ScheduledFuture<?> refreshTask;
    private int shownCount;
    private Map<String, CycleAggregator.CardSpec> rawSpecs = new LinkedHashMap<String, CycleAggregator.CardSpec>();
    private final Map<String, List<String>> deviceEntitiesBySeed = new HashMap<String, List<String>>();
    private final Map<String, String> pendingSeedBySubKey = new HashMap<String, String>();
    private final Set<String> activeSeedsInFlight = new LinkedHashSet<String>();
    private final Map<String, Object> publishedTables = new HashMap<String, Object>();

    @Override
    public void start(PluginHost host, Map<String, Object> settings) {
        this.host = host;
        this.scheduler = Executors.newSingleThreadScheduledExecutor();
        host.subscribe("dashboard.cards");
        host.subscribe("cards.settings");

        host.executeCommand("getCardState", Collections.<String, Object>emptyMap(), (ok, data, error) -> {
            if (ok && data instanceof Map) {
                int shown = readInt(((Map<?, ?>) data).get("shown"));
                updateShown(shown);
            }
        });

        readCardSettingsAndRefresh();
    }

    @Override
    public void configure(Map<String, Object> settings) {
        // All settings live on the individual dashboard cards.
    }

    @Override
    public void execute(String command, Map<String, Object> arguments) {
        if ("refresh".equals(command)) {
            synchronized (this) {
                deviceEntitiesBySeed.clear();
            }
            readCardSettingsAndRefresh();
        }
    }

    @Override
    public void onEvent(String event, Map<String, Object> payload) {
        if ("ks.dashboard.cards".equals(event) && payload != null) {
            updateShown(readInt(payload.get("shown")));
        } else if ("ks.cards.settings".equals(event)) {
            readCardSettingsAndRefresh();
        } else if (event != null && event.startsWith("ks.ha.subscription." + RESOLVE_PREFIX)) {
            handleDiscoveryEvent(event.substring("ks.ha.subscription.".length()), payload);
        }
    }

    @Override
    public void stop() {
        stopPolling();
        if (scheduler != null) {
            scheduler.shutdownNow();
            scheduler = null;
        }
        host = null;
    }

    private void updateShown(int shown) {
        boolean wasHidden = this.shownCount == 0;
        this.shownCount = Math.max(0, shown);
        if (this.shownCount > 0) {
            startPolling();
            if (wasHidden) {
                fetchAllStatistics();
            }
        } else {
            stopPolling();
        }
    }

    private void startPolling() {
        if (scheduler == null || refreshTask != null) return;
        refreshTask = scheduler.scheduleAtFixedRate(
                this::fetchAllStatistics,
                REFRESH_INTERVAL_MINUTES,
                REFRESH_INTERVAL_MINUTES,
                TimeUnit.MINUTES);
    }

    private void stopPolling() {
        if (refreshTask != null) {
            refreshTask.cancel(false);
            refreshTask = null;
        }
    }

    private void readCardSettingsAndRefresh() {
        final PluginHost h = this.host;
        if (h == null) return;
        h.executeCommand("getCardSettings", Collections.<String, Object>emptyMap(), (ok, data, error) -> {
            if (!ok || !(data instanceof Map)) {
                if (error != null) h.status("Failed to read card settings: " + error, true);
                return;
            }
            Object cardsObj = ((Map<?, ?>) data).get("cards");
            if (!(cardsObj instanceof Map)) return;
            Object listObj = ((Map<?, ?>) cardsObj).get(CARD_KEY);
            Map<String, CycleAggregator.CardSpec> specs = new LinkedHashMap<String, CycleAggregator.CardSpec>();
            if (listObj instanceof List) {
                for (Object item : (List<?>) listObj) {
                    if (!(item instanceof Map)) continue;
                    CycleAggregator.CardSpec spec = CycleAggregator.CardSpec.fromConfig((Map<?, ?>) item);
                    specs.put(spec.key, spec);
                }
            }
            synchronized (this) {
                rawSpecs = specs;
            }
            discoverMissingEntities(h, specs);
            fetchAllStatistics();
        });
    }

    private void discoverMissingEntities(PluginHost h, Map<String, CycleAggregator.CardSpec> specs) {
        for (CycleAggregator.CardSpec spec : specs.values()) {
            if (!spec.needsDiscovery()) continue;
            final String seed = spec.seedEntity();
            final String subKey = RESOLVE_PREFIX + Integer.toHexString(seed.hashCode() & 0x7fffffff);
            synchronized (this) {
                if (deviceEntitiesBySeed.containsKey(seed) || activeSeedsInFlight.contains(seed)) {
                    continue;
                }
                activeSeedsInFlight.add(seed);
                pendingSeedBySubKey.put(subKey, seed);
            }

            Map<String, Object> msg = new HashMap<String, Object>();
            msg.put("type", "render_template");
            msg.put("template", "{{ device_entities(device_id('" + seed + "')) | list }}");
            msg.put("report_errors", Boolean.TRUE);
            h.haSubscribe(subKey, msg, (ok, data, error) -> {
                if (!ok) {
                    synchronized (this) {
                        activeSeedsInFlight.remove(seed);
                        pendingSeedBySubKey.remove(subKey);
                    }
                    h.haUnsubscribe(subKey);
                }
            });
        }
    }

    private void handleDiscoveryEvent(String subKey, Map<String, Object> payload) {
        final PluginHost h = this.host;
        final String seed;
        synchronized (this) {
            seed = pendingSeedBySubKey.remove(subKey);
            if (seed != null) activeSeedsInFlight.remove(seed);
        }
        if (h != null) {
            h.haUnsubscribe(subKey);
        }
        if (seed == null || payload == null || !"event".equals(payload.get("type"))) return;

        Object eventObj = payload.get("event");
        if (!(eventObj instanceof Map)) return;
        Map<?, ?> eventMap = (Map<?, ?>) eventObj;
        if (eventMap.containsKey("error")) return;

        Object result = eventMap.get("result");
        List<String> entityIds = new ArrayList<String>();
        if (result instanceof List) {
            for (Object item : (List<?>) result) {
                if (item instanceof String) {
                    entityIds.add((String) item);
                }
            }
        }
        synchronized (this) {
            deviceEntitiesBySeed.put(seed, entityIds);
        }
        fetchAllStatistics();
    }

    private List<CycleAggregator.CardSpec> resolvedSpecs() {
        List<CycleAggregator.CardSpec> out = new ArrayList<CycleAggregator.CardSpec>();
        synchronized (this) {
            for (CycleAggregator.CardSpec raw : rawSpecs.values()) {
                String seed = raw.seedEntity();
                List<String> discovered = !seed.isEmpty() ? deviceEntitiesBySeed.get(seed) : null;
                out.add(discovered != null ? raw.withDiscoveredEntities(discovered) : raw);
            }
        }
        return out;
    }

    void fetchAllStatistics() {
        final PluginHost h = this.host;
        if (h == null) return;

        final List<CycleAggregator.CardSpec> specs = resolvedSpecs();
        if (specs.isEmpty()) {
            h.publishCardData(DATA_KEY, Collections.<String, Object>emptyMap());
            return;
        }

        Set<String> allEntities = new LinkedHashSet<String>();
        int maxDays = 1;
        Map<String, Object> nextTables = new HashMap<String, Object>();
        final Date now = new Date();
        final TimeZone tz = TimeZone.getDefault();

        for (CycleAggregator.CardSpec spec : specs) {
            if (!spec.isConfigured()) {
                nextTables.put(spec.key, CycleAggregator.buildTableData(spec, null, now, tz));
                continue;
            }
            allEntities.addAll(spec.statisticEntities());
            if (spec.days > maxDays) maxDays = spec.days;
        }

        if (allEntities.isEmpty()) {
            publishTables(h, nextTables);
            return;
        }

        Map<String, Object> message = new HashMap<String, Object>();
        message.put("type", "recorder/statistics_during_period");
        message.put("start_time", CycleAggregator.formatIsoUtc(CycleAggregator.startOfWindowUtc(now, maxDays, tz)));
        message.put("end_time", CycleAggregator.formatIsoUtc(now));
        message.put("statistic_ids", new ArrayList<String>(allEntities));
        message.put("period", "day");
        message.put("types", Arrays.asList("change", "mean"));

        h.haCall(message, (ok, data, error) -> {
            if (!ok) {
                h.status("Failed to load statistics: " + error, true);
                Map<String, Object> errorTables = new HashMap<String, Object>(nextTables);
                for (CycleAggregator.CardSpec spec : specs) {
                    if (spec.isConfigured()) {
                        Map<String, Object> tbl = new HashMap<String, Object>();
                        tbl.put("configured", Boolean.TRUE);
                        tbl.put("updated", CycleAggregator.formatClockTime(now, tz));
                        tbl.put("error", error != null ? error : "Unknown error");
                        tbl.put("resolved", new HashMap<String, Object>(spec.toResolvedMap()));
                        tbl.put("rows", new ArrayList<Object>());
                        errorTables.put(spec.key, tbl);
                    }
                }
                publishTables(h, errorTables);
                return;
            }

            Map<?, ?> statsByEntity = data instanceof Map ? (Map<?, ?>) data : Collections.emptyMap();
            Map<String, Object> tables = new HashMap<String, Object>(nextTables);
            for (CycleAggregator.CardSpec spec : specs) {
                if (spec.isConfigured()) {
                    tables.put(spec.key, CycleAggregator.buildTableData(spec, statsByEntity, now, tz));
                }
            }
            h.status("Updated " + tables.size() + " card(s) at " + CycleAggregator.formatClockTime(now, tz), false);
            publishTables(h, tables);
        });
    }

    private void publishTables(PluginHost h, Map<String, Object> tables) {
        synchronized (publishedTables) {
            publishedTables.clear();
            publishedTables.putAll(tables);
        }
        try {
            h.publishCardData(DATA_KEY, tables);
        } catch (Throwable error) {
            h.status("Failed to publish card data: " + error.getMessage(), true);
        }
    }

    private static int readInt(Object raw) {
        if (raw instanceof Number) return ((Number) raw).intValue();
        Double d = CycleAggregator.toFiniteDouble(raw);
        return d != null ? d.intValue() : 0;
    }
}
