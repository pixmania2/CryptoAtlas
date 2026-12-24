package io.cryptoatlas.server;

import io.cryptoatlas.core.algorithm.Verdict;
import io.cryptoatlas.core.map.CryptoMap;
import io.cryptoatlas.core.map.CryptoMap.Edge;
import io.cryptoatlas.core.map.CryptoMap.Node;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

/** The stored maps. */
@Repository
class Maps {

    private final JdbcClient db;

    Maps(JdbcClient db) {
        this.db = db;
    }

    /** One map of all the given scans, in which whatever they share appears once. */
    CryptoMap of(List<Long> scans) {
        return CryptoMap.merge(scans.stream().map(this::of).toList());
    }

    private CryptoMap of(long scan) {
        List<Node> nodes = db.sql("select key, kind, label, detail, verdict, findings from map_node where scan_id = ? order by key").param(scan)
                .query((row, n) -> new Node(row.getString(1), CryptoMap.Kind.valueOf(row.getString(2)), row.getString(3), row.getString(4),
                        row.getString(5) == null ? null : Verdict.valueOf(row.getString(5)), texts(row, 6))).list();
        List<Edge> edges = db.sql("select source, target, link, findings from map_edge where scan_id = ? order by source, target").param(scan)
                .query((row, n) -> new Edge(row.getString(1), row.getString(2), CryptoMap.Link.valueOf(row.getString(3)), texts(row, 4))).list();
        return new CryptoMap(nodes, edges);
    }

    private static List<String> texts(ResultSet row, int column) throws SQLException {
        return List.of((String[]) row.getArray(column).getArray());
    }
}
