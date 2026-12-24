package io.cryptoatlas.server;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Searches the findings of one scan. */
@Repository
class Findings {

    record Row(String id, String algorithm, String family, String primitive, String verdict, String evidence, String resolution,
               String context, String part, String api, String rawValue, String path, int line, String symbol, Boolean reachable,
               Boolean seenRunning) {
    }

    record Choice(String value, long count) {
    }

    /** @param choices for each filter, its values and how many findings each would leave with the other filters kept */
    record Page(long total, List<Row> rows, Map<String, List<Choice>> choices) {
    }

    /** Each filter's column. Values come from the request, so only these names may reach the SQL text. */
    private static final Map<String, String> FILTERS = new LinkedHashMap<>();

    static {
        FILTERS.put("verdict", "verdict");
        FILTERS.put("part", "part");
        FILTERS.put("algorithm", "algorithm");
        FILTERS.put("primitive", "primitive");
        FILTERS.put("evidence", "evidence");
        FILTERS.put("running", "case when seen_running then 'SEEN' when not seen_running then 'NOT_SEEN' else 'NOT_CHECKED' end");
        FILTERS.put("reachable", "case when reachable then 'YES' when not reachable then 'NO' else 'NOT_CHECKED' end");
        FILTERS.put("context", "context");
        FILTERS.put("id", "id");
    }

    private static final Map<String, String> ORDERS = Map.of(
            "verdict", "array_position(array['WEAK','QUANTUM','WITHDRAWN','UNKNOWN','OK'], verdict)",
            "algorithm", "lower(algorithm)",
            "part", "lower(part)",
            "evidence", "array_position(array['NEGOTIATED','OBSERVED','CONFIGURED','REACHABLE','DECLARED'], evidence)",
            "place", "position");

    private final JdbcClient db;

    Findings(JdbcClient db) {
        this.db = db;
    }

    static java.util.Set<String> filters() {
        return FILTERS.keySet();
    }

    /** @param filters for each filter, the values to keep; a filter that is left out keeps everything */
    Page search(long scan, String text, Map<String, List<String>> filters, String order, boolean descending, int offset, int limit) {
        List<Object> values = new ArrayList<>();
        String where = where(scan, text, filters, null, values);
        String by = ORDERS.getOrDefault(order, ORDERS.get("verdict"));
        List<Object> paged = new ArrayList<>(values);
        paged.add(Math.clamp(limit, 1, 500));
        paged.add(Math.max(0, offset));
        List<Row> rows = db.sql("select id, algorithm, family, primitive, verdict, evidence, resolution, context, part, api, raw_value, path, line, "
                        + "symbol, reachable, seen_running from finding where " + where + " order by " + by + (descending ? " desc" : "")
                        + ", position limit ? offset ?")
                .params(paged).query(Row.class).list();
        long total = db.sql("select count(*) from finding where " + where).params(values).query(Long.class).single();

        Map<String, List<Choice>> choices = new LinkedHashMap<>();
        FILTERS.forEach((name, column) -> {
            if (name.equals("id")) {
                return; // its choices are the findings themselves
            }
            List<Object> others = new ArrayList<>();
            String rest = where(scan, text, filters, name, others);
            choices.put(name, db.sql("select " + column + " as value, count(*) as count from finding where " + rest
                    + " group by 1 order by 2 desc, 1").params(others).query(Choice.class).list());
        });
        return new Page(total, rows, choices);
    }

    private static String where(long scan, String text, Map<String, List<String>> filters, String except, List<Object> values) {
        StringBuilder where = new StringBuilder("scan_id = ?");
        values.add(scan);
        if (text != null && !text.isBlank()) {
            for (String word : text.strip().split("\\s+")) {
                where.append(" and strpos(lower(concat_ws(' ', algorithm, raw_value, api, path, symbol, part, id)), lower(?)) > 0");
                values.add(word);
            }
        }
        FILTERS.forEach((name, column) -> {
            List<String> wanted = filters.getOrDefault(name, List.of());
            if (!wanted.isEmpty() && !name.equals(except)) {
                where.append(" and ").append(column).append(" in (").append("?, ".repeat(wanted.size() - 1)).append("?)");
                values.addAll(wanted);
            }
        });
        return where.toString();
    }
}
