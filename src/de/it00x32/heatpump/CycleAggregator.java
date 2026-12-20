// SPDX-License-Identifier: Apache-2.0
package de.it00x32.heatpump;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/**
 * Pure Java 8 aggregation logic for heat pump daily cycle statistics.
 * Mirrors the calculation rules from it00x32/ha-heatpump-cycle-table-card.
 */
final class CycleAggregator {
    private CycleAggregator() {}

    static final int DEFAULT_DAYS = 7;
    static final int MIN_DAYS = 1;
    static final int MAX_DAYS = 31;

    static final class CardSpec {
        final String key;
        final int days;
        final String startsTotalEntity;
        final String heatingStartsEntity;
        final String dhwStartsEntity;
        final String outdoorTempEntity;

        CardSpec(
                String startsTotalEntity,
                String heatingStartsEntity,
                String dhwStartsEntity,
                String outdoorTempEntity,
                int days) {
            this.startsTotalEntity = trimToEmpty(startsTotalEntity);
            this.heatingStartsEntity = trimToEmpty(heatingStartsEntity);
            this.dhwStartsEntity = trimToEmpty(dhwStartsEntity);
            this.outdoorTempEntity = trimToEmpty(outdoorTempEntity);
            this.days = clampDays(days);
            this.key = buildCardKey(
                    this.startsTotalEntity,
                    this.heatingStartsEntity,
                    this.dhwStartsEntity,
                    this.outdoorTempEntity,
                    this.days);
        }

        boolean isConfigured() {
            return !startsTotalEntity.isEmpty() || !heatingStartsEntity.isEmpty() || !dhwStartsEntity.isEmpty();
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
            // Try numeric epoch string first
            Double num = toFiniteDouble(s);
            if (num != null) {
                long ms = num.doubleValue() > 1e12 ? num.longValue() : (long) (num.doubleValue() * 1000.0);
                return new Date(ms);
            }
            // Parse ISO-8601 variants without java.time (minAndroidSdk 24 / Java 8)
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

        // Index stats: entity_id -> dateKey -> stat entry map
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

            // Derive total from heating + dhw if starts_total is missing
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
