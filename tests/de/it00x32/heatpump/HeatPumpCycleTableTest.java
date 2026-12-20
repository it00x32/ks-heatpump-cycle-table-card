// SPDX-License-Identifier: Apache-2.0
package de.it00x32.heatpump;

import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import me.jxl.kiosk.plugins.PluginHost;

public final class HeatPumpCycleTableTest {
    public static void main(String[] args) throws Exception {
        testAggregationWithFullAndTodayRows();
        testResolveFromDeviceEntities();
        testPluginLifecycleAndDiscovery();
        System.out.println("HeatPumpCycleTableTest passed");
    }

    private static void testAggregationWithFullAndTodayRows() {
        TimeZone tz = TimeZone.getTimeZone("Europe/Berlin");
        Date now = CycleAggregator.parseStatTimestamp("2026-12-20T09:15:00+01:00");
        assertTrue(now != null, "now timestamp should parse");

        CycleAggregator.CardSpec spec = new CycleAggregator.CardSpec(
                "sensor.starts_total",
                "sensor.heating_starts",
                "sensor.dhw_starts",
                "sensor.outdoor_temp",
                2);

        Map<String, Object> stats = new HashMap<String, Object>();
        stats.put("sensor.starts_total", Arrays.asList(
                stat("2026-12-18T00:00:00+01:00", 10, null),
                stat("2026-12-19T00:00:00+01:00", 14, null),
                stat("2026-12-20T00:00:00+01:00", 3, null)));
        stats.put("sensor.heating_starts", Arrays.asList(
                stat("2026-12-18T00:00:00+01:00", 8, null),
                stat("2026-12-19T00:00:00+01:00", 11, null),
                stat("2026-12-20T00:00:00+01:00", 2, null)));
        stats.put("sensor.dhw_starts", Arrays.asList(
                stat("2026-12-18T00:00:00+01:00", 2, null),
                stat("2026-12-19T00:00:00+01:00", 3, null),
                stat("2026-12-20T00:00:00+01:00", 1, null)));
        stats.put("sensor.outdoor_temp", Arrays.asList(
                stat("2026-12-18T00:00:00+01:00", null, 4.0),
                stat("2026-12-19T00:00:00+01:00", null, 2.0),
                stat("2026-12-20T00:00:00+01:00", null, 3.0)));

        Map<String, Object> table = CycleAggregator.buildTableData(spec, stats, now, tz);
        assertEquals(Boolean.TRUE, table.get("configured"), "configured");
        assertEquals("09:15", table.get("updated"), "updated");

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) table.get("rows");
        assertEquals(3, rows.size(), "3 rows (2 past + today)");
        assertEquals("18.12.2026", rows.get(0).get("date"), "day -2 date");
        assertEquals(10, rows.get(0).get("starts"), "day -2 starts");
        assertEquals(Boolean.FALSE, rows.get(0).get("is_today"), "day -2 is_today");
        assertEquals("20.12.2026", rows.get(2).get("date"), "today date");
        assertEquals(Boolean.TRUE, rows.get(2).get("is_today"), "today is_today");
        assertEquals(24, table.get("prior_starts"), "prior starts");
        assertEquals(3, table.get("today_starts"), "today starts");

        @SuppressWarnings("unchecked")
        Map<String, Object> totals = (Map<String, Object>) table.get("totals");
        assertEquals(27, totals.get("starts"), "total starts");
        assertEquals(21, totals.get("heating"), "total heating");
        assertEquals(6, totals.get("dhw"), "total dhw");
        assertEquals(3.0, totals.get("outdoor"), "mean outdoor");

        @SuppressWarnings("unchecked")
        Map<String, Object> averages = (Map<String, Object>) table.get("averages");
        assertEquals(2, averages.get("full_days"), "full_days");
        assertEquals(12.0, averages.get("starts"), "avg starts");
        assertEquals(9.5, averages.get("heating"), "avg heating");
        assertEquals(2.5, averages.get("dhw"), "avg dhw");
    }

    private static void testResolveFromDeviceEntities() {
        List<String> deviceEntities = Arrays.asList(
                "sensor.warmepumpe_h13_starts_gesamt",
                "sensor.warmepumpe_h13_heiz_starts_gesamt",
                "sensor.warmepumpe_h13_warmwasser_starts_gesamt",
                "sensor.warmepumpe_h13_starts_heute",
                "sensor.warmepumpe_h13_heiz_starts_heute",
                "sensor.warmepumpe_h13_warmwasser_starts_heute",
                "sensor.warmepumpe_h13_betriebsmodus",
                "sensor.warmepumpe_h13_o_taktlaufzeit_24h",
                "sensor.warmepumpe_h13_o_taktlaufzeit_7_tage",
                "button.warmepumpe_h13_reset");

        Map<String, String> explicit = new HashMap<String, String>();
        explicit.put("starts_total_entity", "sensor.custom_total");
        Map<String, String> resolved = CycleAggregator.resolveFromDeviceEntities(deviceEntities, explicit);

        assertEquals("sensor.custom_total", resolved.get("starts_total_entity"), "explicit wins");
        assertEquals("sensor.warmepumpe_h13_heiz_starts_gesamt", resolved.get("heating_starts_entity"), "heating");
        assertEquals("sensor.warmepumpe_h13_warmwasser_starts_gesamt", resolved.get("dhw_starts_entity"), "dhw");
        assertEquals("sensor.warmepumpe_h13_starts_heute", resolved.get("starts_today_entity"), "starts today");
        assertEquals("sensor.warmepumpe_h13_heiz_starts_heute", resolved.get("heating_starts_today_entity"), "heating today");
        assertEquals("sensor.warmepumpe_h13_warmwasser_starts_heute", resolved.get("dhw_starts_today_entity"), "dhw today");
        assertEquals("sensor.warmepumpe_h13_betriebsmodus", resolved.get("mode_entity"), "mode");
        assertEquals("sensor.warmepumpe_h13_o_taktlaufzeit_24h", resolved.get("avg_duration_24h_entity"), "dur 24h");
        assertEquals("sensor.warmepumpe_h13_o_taktlaufzeit_7_tage", resolved.get("avg_duration_7d_entity"), "dur 7d");
    }

    private static void testPluginLifecycleAndDiscovery() throws Exception {
        FakeHost host = new FakeHost();
        HeatPumpCycleTablePlugin plugin = new HeatPumpCycleTablePlugin();
        plugin.start(host, Collections.<String, Object>emptyMap());
        assertTrue(host.lastPublished != null, "plugin should publish card data");
        assertEquals("heatpump", host.lastDataKey, "data key");
        assertTrue(host.lastSubKey != null && host.lastSubKey.startsWith("resolve_"), "should start discovery subscription");

        // Simulate HA render_template event returning sibling device entities
        Map<String, Object> inner = new HashMap<String, Object>();
        inner.put("result", Arrays.asList(
                "sensor.warmepumpen_startzahler_starts_gesamt",
                "sensor.warmepumpen_startzahler_heiz_starts_gesamt",
                "sensor.warmepumpen_startzahler_warmwasser_starts_gesamt",
                "sensor.warmepumpen_startzahler_betriebsmodus"));
        Map<String, Object> payload = new HashMap<String, Object>();
        payload.put("type", "event");
        payload.put("event", inner);
        plugin.onEvent("ks.ha.subscription." + host.lastSubKey, payload);

        assertEquals(host.lastSubKey, host.lastUnsubKey, "should unsubscribe after receiving result");

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) host.lastPublished.get("items");
        assertTrue(items != null && items.size() == 1, "should publish 1 item");
        Map<String, Object> tbl = items.get(0);
        assertEquals("sensor.warmepumpen_startzahler_starts_gesamt", tbl.get("match_total"), "match_total");
        assertEquals("sensor.gw2000a_outdoor_temperature", tbl.get("match_temp"), "match_temp");
        assertEquals(7, tbl.get("match_days"), "match_days");
        @SuppressWarnings("unchecked")
        Map<String, Object> resolved = (Map<String, Object>) tbl.get("resolved");
        assertEquals("sensor.warmepumpen_startzahler_heiz_starts_gesamt", resolved.get("heating_starts_entity"), "auto-resolved heating");
        assertEquals("sensor.warmepumpen_startzahler_betriebsmodus", resolved.get("mode_entity"), "auto-resolved mode");

        plugin.stop();
    }

    private static Map<String, Object> stat(String start, Integer change, Double mean) {
        Map<String, Object> m = new HashMap<String, Object>();
        m.put("start", start);
        if (change != null) m.put("change", change);
        if (mean != null) m.put("mean", mean);
        return m;
    }

    private static void assertTrue(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void assertEquals(Object expected, Object actual, String message) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(message + ": expected=" + expected + ", actual=" + actual);
        }
    }

    private static final class FakeHost implements PluginHost {
        String lastDataKey;
        String lastSubKey;
        String lastUnsubKey;
        Map<String, Object> lastPublished;

        @Override
        public void subscribe(String event) {}

        @Override
        public void executeCommand(String command, Map<String, Object> arguments, CommandCallback callback) {
            if ("getCardState".equals(command)) {
                Map<String, Object> res = new HashMap<String, Object>();
                res.put("placed", 1);
                res.put("shown", 1);
                callback.onResult(true, res, null);
            } else if ("getCardSettings".equals(command)) {
                Map<String, Object> card = new HashMap<String, Object>();
                card.put("starts_total_entity", "sensor.warmepumpen_startzahler_starts_gesamt");
                card.put("outdoor_temp_entity", "sensor.gw2000a_outdoor_temperature");
                card.put("days", 7);
                Map<String, Object> cards = new HashMap<String, Object>();
                cards.put("cycle-table", Collections.singletonList(card));
                Map<String, Object> res = new HashMap<String, Object>();
                res.put("cards", cards);
                callback.onResult(true, res, null);
            }
        }

        @Override
        public void haSubscribe(String key, Map<String, Object> message, CommandCallback callback) {
            this.lastSubKey = key;
            callback.onResult(true, Collections.emptyMap(), null);
        }

        @Override
        public void haUnsubscribe(String key) {
            this.lastUnsubKey = key;
        }

        @Override
        public void haCall(Map<String, Object> message, CommandCallback callback) {
            assertEquals("recorder/statistics_during_period", message.get("type"), "haCall type");
            Map<String, Object> res = new HashMap<String, Object>();
            res.put("sensor.warmepumpen_startzahler_starts_gesamt", Collections.singletonList(
                    stat("2026-12-19T00:00:00Z", 5, null)));
            callback.onResult(true, res, null);
        }

        @Override
        public void publishCardData(String key, Map<String, Object> data) {
            this.lastDataKey = key;
            this.lastPublished = data;
        }

        @Override public void showWindow(String title, String message, String buttonLabel) {}
        @Override public void hideWindow() {}
        @Override public void log(String message) {}
        @Override public void status(String message, boolean error) {}
    }
}
