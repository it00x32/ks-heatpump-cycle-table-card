// SPDX-License-Identifier: Apache-2.0
package de.it00x32.heatpump;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.regex.Pattern;

/**
 * Pure Java 8 aggregation and entity auto-discovery logic for heat pump daily
 * cycle statistics. Mirrors the rules from it00x32/ha-heatpump-cycle-table-card.
 */
final class CycleAggregator {
    private CycleAggregator() {}

    static final int DEFAULT_DAYS = 7;
    static final int MIN_DAYS = 1;
    static final int MAX_DAYS = 31;

    private static final Pattern VALID_ENTITY_ID = Pattern.compile("^[a-z0-9_]+\\.[a-z0-9_]+$");

    private static final String[][] ENTITY_ID_FALLBACK_PATTERNS = new String[][] {
        {"heating_starts_today_entity", "(heating_starts_today|heiz_starts_heute)$"},
        {"dhw_starts_today_entity", "(dhw_starts_today|warmwasser_starts_heute|hot_water_starts_today)$"},
        {"starts_today_entity", "(starts_today|starts_heute)$"},
        {"heating_starts_entity", "(heating_starts_total|heiz_starts_gesamt)$"},
        {"dhw_starts_entity", "(dhw_starts_total|warmwasser_starts_gesamt|hot_water_starts_total)$"},
        {"starts_total_entity", "(starts_total|starts_gesamt)$"},
        {"mode_entity", "(mode|betriebsmodus|operating_mode)$"},
        {"avg_duration_24h_entity", "(avg_cycle_duration_24h|taktlaufzeit_24h|duration_24h)$"},
        {"avg_duration_7d_entity", "(avg_cycle_duration_7d|taktlaufzeit_7_tage|taktlaufzeit_7d|duration_7d)$"}
    };

    private static final Pattern[] COMPILED_PATTERNS = compilePatterns();

    private static Pattern[] compilePatterns() {
        Pattern[] compiled = new Pattern[ENTITY_ID_FALLBACK_PATTERNS.length];
        for (int i = 0; i < ENTITY_ID_FALLBACK_PATTERNS.length; i++) {
            compiled[i] = Pattern.compile(ENTITY_ID_FALLBACK_PATTERNS[i][1], Pattern.CASE_INSENSITIVE);
        }
        return compiled;
    }

    static boolean isValidEntityId(String entityId) {
        return entityId != null && entityId.length() <= 255 && VALID_ENTITY_ID.matcher(entityId).matches();
    }

    static final class CardSpec {
        final String key;
        final int days;
        final String startsTotalEntity;
        final String heatingStartsEntity;
        final String dhwStartsEntity;
        final String outdoorTempEntity;
        final String startsTodayEntity;
        final String heatingStartsTodayEntity;
        final String dhwStartsTodayEntity;
        final String modeEntity;
        final String avgDuration24hEntity;
        final String avgDuration7dEntity;

        CardSpec(
                String startsTotalEntity,
                String heatingStartsEntity,
                String dhwStartsEntity,
                String outdoorTempEntity,
                int days) {
            this(startsTotalEntity, heatingStartsEntity, dhwStartsEntity, outdoorTempEntity,
                    "", "", "", "", "", "", days, null);
        }

        CardSpec(
                String startsTotalEntity,
                String heatingStartsEntity,
                String dhwStartsEntity,
                String outdoorTempEntity,
                String startsTodayEntity,
                String heatingStartsTodayEntity,
                String dhwStartsTodayEntity,
                String modeEntity,
                String avgDuration24hEntity,
                String avgDuration7dEntity,
                int days,
                String explicitKey) {
            this.startsTotalEntity = trimToEmpty(startsTotalEntity);
            this.heatingStartsEntity = trimToEmpty(heatingStartsEntity);
            this.dhwStartsEntity = trimToEmpty(dhwStartsEntity);
            this.outdoorTempEntity = trimToEmpty(outdoorTempEntity);
            this.startsTodayEntity = trimToEmpty(startsTodayEntity);
            this.heatingStartsTodayEntity = trimToEmpty(heatingStartsTodayEntity);
            this.dhwStartsTodayEntity = trimToEmpty(dhwStartsTodayEntity);
            this.modeEntity = trimToEmpty(modeEntity);
            this.avgDuration24hEntity = trimToEmpty(avgDuration24hEntity);
            this.avgDuration7dEntity = trimToEmpty(avgDuration7dEntity);
            this.days = clampDays(days);
            this.key = explicitKey != null
                    ? explicitKey
                    : buildCardKey(
                            this.startsTotalEntity,
                            this.heatingStartsEntity,
                            this.dhwStartsEntity,
                            this.outdoorTempEntity,
                            this.days);
        }

        static CardSpec fromConfig(Map<?, ?> cfg) {
            return new CardSpec(
                    trimToEmpty(cfg.get("starts_total_entity")),
                    trimToEmpty(cfg.get("heating_starts_entity")),
                    trimToEmpty(cfg.get("dhw_starts_entity")),
                    trimToEmpty(cfg.get("outdoor_temp_entity")),
                    trimToEmpty(cfg.get("starts_today_entity")),
                    trimToEmpty(cfg.get("heating_starts_today_entity")),
                    trimToEmpty(cfg.get("dhw_starts_today_entity")),
                    trimToEmpty(cfg.get("mode_entity")),
                    trimToEmpty(cfg.get("avg_duration_24h_entity")),
                    trimToEmpty(cfg.get("avg_duration_7d_entity")),
                    clampDays(cfg.get("days")),
                    null);
        }

        boolean isConfigured() {
            return !startsTotalEntity.isEmpty() || !heatingStartsEntity.isEmpty() || !dhwStartsEntity.isEmpty();
        }

        /** Returns one explicit counter entity that can seed device auto-discovery, or empty string. */
        String seedEntity() {
            String[] candidates = new String[] {
                startsTotalEntity,
                heatingStartsEntity,
                dhwStartsEntity,
                startsTodayEntity,
                heatingStartsTodayEntity,
                dhwStartsTodayEntity,
                modeEntity,
                avgDuration24hEntity,
                avgDuration7dEntity
            };
            for (String c : candidates) {
                if (isValidEntityId(c)) return c;
            }
            return "";
        }

        /** True when at least one sibling counter field is empty and a valid seed entity exists. */
        boolean needsDiscovery() {
            if (seedEntity().isEmpty()) return false;
            return startsTotalEntity.isEmpty()
                    || heatingStartsEntity.isEmpty()
                    || dhwStartsEntity.isEmpty()
                    || startsTodayEntity.isEmpty()
                    || heatingStartsTodayEntity.isEmpty()
                    || dhwStartsTodayEntity.isEmpty()
                    || modeEntity.isEmpty()
                    || avgDuration24hEntity.isEmpty()
                    || avgDuration7dEntity.isEmpty();
        }

        CardSpec withDiscoveredEntities(List<String> deviceEntities) {
            if (deviceEntities == null || deviceEntities.isEmpty()) return this;
            Map<String, String> explicit = toResolvedMap();
            Map<String, String> merged = resolveFromDeviceEntities(deviceEntities, explicit);
            return new CardSpec(
                    merged.get("starts_total_entity"),
                    merged.get("heating_starts_entity"),
                    merged.get("dhw_starts_entity"),
                    this.outdoorTempEntity,
                    merged.get("starts_today_entity"),
                    merged.get("heating_starts_today_entity"),
                    merged.get("dhw_starts_today_entity"),
                    merged.get("mode_entity"),
                    merged.get("avg_duration_24h_entity"),
                    merged.get("avg_duration_7d_entity"),
                    this.days,
                    this.key);
        }

        Map<String, String> toResolvedMap() {
            Map<String, String> map = new LinkedHashMap<String, String>();
            map.put("starts_total_entity", startsTotalEntity);
            map.put("heating_starts_entity", heatingStartsEntity);
            map.put("dhw_starts_entity", dhwStartsEntity);
            map.put("starts_today_entity", startsTodayEntity);
            map.put("heating_starts_today_entity", heatingStartsTodayEntity);
            map.put("dhw_starts_today_entity", dhwStartsTodayEntity);
            map.put("mode_entity", modeEntity);
            map.put("avg_duration_24h_entity", avgDuration24hEntity);
            map.put("avg_duration_7d_entity", avgDuration7dEntity);
            return map;
        }

        List<String> statisticEntities() {
            List<String> list = new ArrayList<String>();
            if (!startsTotalEntity.isEmpty()) list.add(startsTotalEntity);
            if (!heatingStartsEntity.isEmpty() && !list.contains(heatingStartsEntity)) list.add(heatingStartsEntity);
            if (!dhwStartsEntity.isEmpty() && !list.contains(dhwStartsEntity)) list.add(dhwStartsEntity);
            if (!outdoorTempEntity.isEmpty() && !list.contains(outdoorTempEntity)) list.add(outdoorTempEntity);
            return list;
        }
    }

    /**
     * Resolve missing heatpump_cycle_counter sensor entity IDs from a device's entity list.
     * Explicit entries in {@code explicitConfig} always win.
     */
    static Map<String, String> resolveFromDeviceEntities(
            List<String> deviceEntities,
            Map<String, String> explicitConfig) {
        Map<String, String> resolved = new LinkedHashMap<String, String>();
        if (explicitConfig != null) {
            for (Map.Entry<String, String> e : explicitConfig.entrySet()) {
                resolved.put(e.getKey(), trimToEmpty(e.getValue()));
            }
        }
        if (deviceEntities == null) return resolved;

        for (String entityId : deviceEntities) {
            if (entityId == null || !entityId.startsWith("sensor.")) continue;
            for (int i = 0; i < ENTITY_ID_FALLBACK_PATTERNS.length; i++) {
                String field = ENTITY_ID_FALLBACK_PATTERNS[i][0];
                if (COMPILED_PATTERNS[i].matcher(entityId).find()) {
                    String current = resolved.get(field);
                    if (current == null || current.isEmpty()) {
                        resolved.put(field, entityId);
                    }
                    break;
                }
            }
        }
        return resolved;
    }

    static String buildCardKey(
            String startsTotalEntity,
            String heatingStartsEntity,
            String dhwStartsEntity,
            String outdoorTempEntity,
            int days) {
        return trimToEmpty(startsTotalEntity)
                + "|" + trimToEmpty(heatingStartsEntity)
                + "|" + trimToEmpty(dhwStartsEntity)
                + "|" + trimToEmpty(outdoorTempEntity)
                + "|" + clampDays(days);
    }

    static int clampDays(Object raw) {
        Double parsed = toFiniteDouble(raw);
        if (parsed == null) return DEFAULT_DAYS;
        int d = (int) Math.round(parsed.doubleValue());
        if (d < MIN_DAYS) return MIN_DAYS;
        if (d > MAX_DAYS) return MAX_DAYS;
        return d;
    }

    static String trimToEmpty(Object raw) {
        if (!(raw instanceof String)) return "";
        return ((String) raw).trim();
    }

    static Double toFiniteDouble(Object raw) {
        if (raw == null) return null;
        if (raw instanceof Number) {
            double v = ((Number) raw).doubleValue();
            return Double.isFinite(v) ? Double.valueOf(v) : null;
        }
        if (raw instanceof String) {
            String s = ((String) raw).trim();
            if (s.isEmpty() || "unknown".equalsIgnoreCase(s) || "unavailable".equalsIgnoreCase(s)) {
                return null;
            }
            try {
                double v = Double.parseDouble(s);
                return Double.isFinite(v) ? Double.valueOf(v) : null;
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    static Date parseStatTimestamp(Object raw) {
        if (raw == null) return null;
        if (raw instanceof Number) {
            double v = ((Number) raw).doubleValue();
            if (!Double.isFinite(v)) return null;
            long ms = v > 1e12 ? (long) v : (long) (v * 1000.0);
            return new Date(ms);
        }
        if (raw instanceof String) {
            String s = ((String) raw).trim();
            if (s.isEmpty()) return null;
            Double num = toFiniteDouble(s);
            if (num != null) {
                long ms = num.doubleValue() > 1e12 ? num.longValue() : (long) (num.doubleValue() * 1000.0);
                return new Date(ms);
            }
            String[] patterns = new String[] {
                "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
                "yyyy-MM-dd'T'HH:mm:ssXXX",
                "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
                "yyyy-MM-dd'T'HH:mm:ss'Z'",
                "yyyy-MM-dd'T'HH:mm:ss",
                "yyyy-MM-dd"
            };
            String normalized = normalizeIsoOffset(s);
            for (String pattern : patterns) {
                try {
                    SimpleDateFormat fmt = new SimpleDateFormat(pattern, Locale.US);
                    if (pattern.endsWith("'Z'")) {
                        fmt.setTimeZone(TimeZone.getTimeZone("UTC"));
                    }
                    fmt.setLenient(false);
                    Date parsed = fmt.parse(pattern.contains("XXX") ? normalized : s);
                    if (parsed != null) return parsed;
                } catch (ParseException ignored) {
                    // Try next format
                }
            }
        }
        return null;
    }

    private static String normalizeIsoOffset(String s) {
        if (s.endsWith("Z") || s.endsWith("z")) {
            return s.substring(0, s.length() - 1) + "+00:00";
        }
        return s;
    }

    static String toLocalDateKey(Date date, TimeZone tz) {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        fmt.setTimeZone(tz);
        return fmt.format(date);
    }

    static String formatDateLabel(String dateKey) {
        String[] parts = dateKey.split("-");
        if (parts.length != 3) return dateKey;
        return parts[2] + "." + parts[1] + "." + parts[0];
    }

    static String formatClockTime(Date now, TimeZone tz) {
        SimpleDateFormat fmt = new SimpleDateFormat("HH:mm", Locale.US);
        fmt.setTimeZone(tz);
        return fmt.format(now);
    }

    static String formatIsoUtc(Date date) {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        fmt.setTimeZone(TimeZone.getTimeZone("UTC"));
        return fmt.format(date);
    }

    static Date startOfWindowUtc(Date now, int days, TimeZone tz) {
        Calendar cal = Calendar.getInstance(tz);
        cal.setTime(now);
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        cal.add(Calendar.DAY_OF_MONTH, -days);
        return cal.getTime();
    }

    static Map<String, Object> buildTableData(
            CardSpec spec,
            Map<?, ?> statsByEntity,
            Date now,
            TimeZone tz) {
        Map<String, Object> out = new HashMap<String, Object>();
        out.put("configured", Boolean.valueOf(spec.isConfigured()));
        out.put("updated", formatClockTime(now, tz));
        out.put("error", null);
        out.put("resolved", new HashMap<String, Object>(spec.toResolvedMap()));

        if (!spec.isConfigured()) {
            out.put("rows", new ArrayList<Object>());
            return out;
        }

        String todayKey = toLocalDateKey(now, tz);
        Calendar cal = Calendar.getInstance(tz);
        cal.setTime(now);
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);

        List<String> dateKeys = new ArrayList<String>();
        for (int offset = spec.days; offset >= 0; offset--) {
            Calendar day = (Calendar) cal.clone();
            day.add(Calendar.DAY_OF_MONTH, -offset);
            dateKeys.add(toLocalDateKey(day.getTime(), tz));
        }

        Map<String, Map<String, Map<?, ?>>> indexed = new HashMap<String, Map<String, Map<?, ?>>>();
        if (statsByEntity != null) {
            for (Map.Entry<?, ?> entry : statsByEntity.entrySet()) {
                if (!(entry.getKey() instanceof String) || !(entry.getValue() instanceof List)) continue;
                String entityId = (String) entry.getKey();
                Map<String, Map<?, ?>> byDate = new HashMap<String, Map<?, ?>>();
                for (Object item : (List<?>) entry.getValue()) {
                    if (!(item instanceof Map)) continue;
                    Map<?, ?> stat = (Map<?, ?>) item;
                    Date dt = parseStatTimestamp(stat.get("start"));
                    if (dt != null) {
                        byDate.put(toLocalDateKey(dt, tz), stat);
                    }
                }
                indexed.put(entityId, byDate);
            }
        }

        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
        int sumStarts = 0;
        boolean hasStarts = false;
        int sumHeating = 0;
        boolean hasHeating = false;
        int sumDhw = 0;
        boolean hasDhw = false;
        double sumTemp = 0.0;
        int countTemp = 0;

        int priorStarts = 0;
        boolean hasPriorStarts = false;
        int priorHeating = 0;
        boolean hasPriorHeating = false;
        int priorDhw = 0;
        boolean hasPriorDhw = false;

        Integer todayStarts = null;
        Integer todayHeating = null;
        Integer todayDhw = null;

        int fullDaysCount = 0;
        int fullStartsSum = 0;
        int fullHeatingSum = 0;
        int fullHeatingCount = 0;
        int fullDhwSum = 0;
        int fullDhwCount = 0;

        int allStartsCount = 0;
        int allHeatingCount = 0;
        int allDhwCount = 0;

        for (String dateKey : dateKeys) {
            boolean isToday = dateKey.equals(todayKey);
            Integer starts = getChange(indexed, spec.startsTotalEntity, dateKey);
            Integer heating = getChange(indexed, spec.heatingStartsEntity, dateKey);
            Integer dhw = getChange(indexed, spec.dhwStartsEntity, dateKey);
            Double outdoor = getMean(indexed, spec.outdoorTempEntity, dateKey);

            if (starts == null && (heating != null || dhw != null)) {
                starts = Integer.valueOf((heating != null ? heating.intValue() : 0)
                        + (dhw != null ? dhw.intValue() : 0));
            }

            Map<String, Object> row = new HashMap<String, Object>();
            row.put("date", formatDateLabel(dateKey));
            row.put("date_key", dateKey);
            row.put("is_today", Boolean.valueOf(isToday));
            row.put("starts", starts);
            row.put("heating", heating);
            row.put("dhw", dhw);
            row.put("outdoor", outdoor != null ? round1(outdoor.doubleValue()) : null);
            rows.add(row);

            if (starts != null) {
                sumStarts += starts.intValue();
                hasStarts = true;
                allStartsCount++;
                if (isToday) {
                    todayStarts = starts;
                } else {
                    priorStarts += starts.intValue();
                    hasPriorStarts = true;
                    fullDaysCount++;
                    fullStartsSum += starts.intValue();
                }
            }
            if (heating != null) {
                sumHeating += heating.intValue();
                hasHeating = true;
                allHeatingCount++;
                if (isToday) {
                    todayHeating = heating;
                } else {
                    priorHeating += heating.intValue();
                    hasPriorHeating = true;
                }
            }
            if (dhw != null) {
                sumDhw += dhw.intValue();
                hasDhw = true;
                allDhwCount++;
                if (isToday) {
                    todayDhw = dhw;
                } else {
                    priorDhw += dhw.intValue();
                    hasPriorDhw = true;
                }
            }
            if (!isToday && starts != null) {
                if (heating != null) {
                    fullHeatingSum += heating.intValue();
                    fullHeatingCount++;
                }
                if (dhw != null) {
                    fullDhwSum += dhw.intValue();
                    fullDhwCount++;
                }
            }
            if (outdoor != null) {
                sumTemp += outdoor.doubleValue();
                countTemp++;
            }
        }

        Map<String, Object> totals = new HashMap<String, Object>();
        totals.put("starts", hasStarts ? Integer.valueOf(sumStarts) : null);
        totals.put("heating", hasHeating ? Integer.valueOf(sumHeating) : null);
        totals.put("dhw", hasDhw ? Integer.valueOf(sumDhw) : null);
        totals.put("outdoor", countTemp > 0 ? round1(sumTemp / countTemp) : null);

        Map<String, Object> averages = new HashMap<String, Object>();
        averages.put("full_days", Integer.valueOf(fullDaysCount));
        if (fullDaysCount > 0) {
            averages.put("starts", round1((double) fullStartsSum / fullDaysCount));
            averages.put("heating", fullHeatingCount > 0 ? round1((double) fullHeatingSum / fullHeatingCount) : null);
            averages.put("dhw", fullDhwCount > 0 ? round1((double) fullDhwSum / fullDhwCount) : null);
        } else {
            averages.put("starts", allStartsCount > 0 ? round1((double) sumStarts / allStartsCount) : null);
            averages.put("heating", allHeatingCount > 0 ? round1((double) sumHeating / allHeatingCount) : null);
            averages.put("dhw", allDhwCount > 0 ? round1((double) sumDhw / allDhwCount) : null);
        }

        out.put("rows", rows);
        out.put("totals", totals);
        out.put("averages", averages);
        out.put("prior_starts", hasPriorStarts ? Integer.valueOf(priorStarts) : null);
        out.put("prior_heating", hasPriorHeating ? Integer.valueOf(priorHeating) : null);
        out.put("prior_dhw", hasPriorDhw ? Integer.valueOf(priorDhw) : null);
        out.put("today_starts", todayStarts);
        out.put("today_heating", todayHeating);
        out.put("today_dhw", todayDhw);
        return out;
    }

    private static Integer getChange(
            Map<String, Map<String, Map<?, ?>>> indexed,
            String entityId,
            String dateKey) {
        if (entityId == null || entityId.isEmpty()) return null;
        Map<String, Map<?, ?>> byDate = indexed.get(entityId);
        if (byDate == null) return null;
        Map<?, ?> stat = byDate.get(dateKey);
        if (stat == null) return null;
        Double v = toFiniteDouble(stat.get("change"));
        if (v == null) return null;
        return Integer.valueOf(Math.max(0, (int) Math.round(v.doubleValue())));
    }

    private static Double getMean(
            Map<String, Map<String, Map<?, ?>>> indexed,
            String entityId,
            String dateKey) {
        if (entityId == null || entityId.isEmpty()) return null;
        Map<String, Map<?, ?>> byDate = indexed.get(entityId);
        if (byDate == null) return null;
        Map<?, ?> stat = byDate.get(dateKey);
        if (stat == null) return null;
        return toFiniteDouble(stat.get("mean"));
    }

    private static Double round1(double v) {
        return Double.valueOf(Math.round(v * 10.0) / 10.0);
    }
}
