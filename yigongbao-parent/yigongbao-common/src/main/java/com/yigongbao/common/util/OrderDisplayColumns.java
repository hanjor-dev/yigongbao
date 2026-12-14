package com.yigongbao.common.util;

import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import com.fasterxml.jackson.annotation.JsonAnyGetter;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import java.io.IOException;

/** Applies the same merge to defaults, saved preferences and requests from older clients. */
public final class OrderDisplayColumns {
    private OrderDisplayColumns() {}

    /** Preserve fields introduced by other client versions when reading and writing preferences. */
    public abstract static class Extensible implements java.io.Serializable {
        private final Map<String, Object> extensions = new LinkedHashMap<>();

        @JsonAnyGetter
        public Map<String, Object> extensions() { return extensions; }

        @JsonAnySetter
        public void putExtension(String key, Object value) { extensions.put(key, value); }
    }

    @FunctionalInterface
    public interface Decoder {
        Configuration read(String json) throws IOException;
    }

    public abstract static class Configuration extends Extensible {
        public abstract List<? extends Column> getColumns();

        /** Older clients may submit just the fields they understand when saving a width or sort. */
        public void retainExtensions(String savedJson, Decoder decoder) {
            if (savedJson == null || savedJson.isBlank()) return;
            try {
                Configuration saved = decoder.read(savedJson);
                if (saved == null) return;
                copyMissing(saved.extensions(), extensions());
                if (saved.getColumns() == null || getColumns() == null) return;
                Map<String, Column> previous = new HashMap<>();
                for (Column column : saved.getColumns()) {
                    if (column != null) previous.put(column.getField(), column);
                }
                for (Column column : getColumns()) {
                    if (column == null) continue;
                    Column old = previous.get(column.getField());
                    if (old != null) copyMissing(old.extensions(), column.extensions());
                }
            } catch (IOException ignored) {
                // A fresh save can replace a previously unreadable preference document.
            }
        }

        private static void copyMissing(Map<String, Object> source, Map<String, Object> target) {
            source.forEach((key, value) -> {
                if (!target.containsKey(key)) target.put(key, value);
            });
        }
    }

    public interface Column {
        Map<String, Object> extensions();
        String getField();
        void setField(String value);
        String getLabel();
        void setLabel(String value);
        Boolean getVisible();
        void setVisible(Boolean value);
    }

    private static int priority(String field, String canonical) {
        if (canonical.equals(field)) return 3;
        if ("orderNo".equals(field) || "orderCode".equals(field)) return 2;
        return "publicOrderCode".equals(field) ? 1 : 0;
    }

    public static <T extends Column> List<T> merge(List<T> columns, String canonical, String defaultLabel) {
        if (columns == null) return null;
        int selectedIndex = -1;
        int highest = 0;
        boolean visible = false;
        for (int i = 0; i < columns.size(); i++) {
            T item = columns.get(i);
            int rank = item == null ? 0 : priority(item.getField(), canonical);
            if (rank == 0) continue;
            visible |= Boolean.TRUE.equals(item.getVisible());
            if (rank > highest) {
                selectedIndex = i;
                highest = rank;
            }
        }
        if (selectedIndex < 0) return columns;
        T selected = columns.get(selectedIndex);
        List<T> result = new ArrayList<>(columns.size());
        for (int i = 0; i < columns.size(); i++) {
            T item = columns.get(i);
            if (i == selectedIndex || item == null || priority(item.getField(), canonical) == 0) result.add(item);
        }
        if (highest == 1 || selected.getLabel() == null || selected.getLabel().isBlank()
                || "虚拟单号".equals(selected.getLabel().trim())) selected.setLabel(defaultLabel);
        selected.setField(canonical);
        if (visible) selected.setVisible(true);
        return result;
    }
}
