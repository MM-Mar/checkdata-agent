package com.checkdata.agent.sys.service;

import com.checkdata.agent.sys.dto.TableQueryDTO;
import jakarta.annotation.PostConstruct;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Slf4j
@Service
public class TableQueryService {

    private static final int MAX_EXPORT_ROWS = 50000;
    private static final Set<String> ALLOWED_TABLES = Set.of(
            "actor", "address", "category", "city", "country",
            "customer", "film", "film_actor", "film_category", "film_text",
            "inventory", "language", "payment", "rental", "store"
    );

    private static final Map<String, String> TABLE_LABELS = Map.ofEntries(
            Map.entry("actor", "actor"),
            Map.entry("address", "address"),
            Map.entry("category", "category"),
            Map.entry("city", "city"),
            Map.entry("country", "country"),
            Map.entry("customer", "customer"),
            Map.entry("film", "film"),
            Map.entry("film_actor", "film_actor"),
            Map.entry("film_category", "film_category"),
            Map.entry("film_text", "film_text"),
            Map.entry("inventory", "inventory"),
            Map.entry("language", "language"),
            Map.entry("payment", "payment"),
            Map.entry("rental", "rental"),
            Map.entry("store", "store")
    );

    private final JdbcTemplate jdbc;
    private final DataSource dataSource;

    public TableQueryService(
            @Qualifier("jdbcTemplate") JdbcTemplate jdbc,
            DataSource dataSource) {
        this.jdbc = jdbc;
        this.dataSource = dataSource;
    }

    private final Map<String, List<ColumnInfo>> schemaCache = new LinkedHashMap<>();
    private final Map<String, Long> rowCountCache = new LinkedHashMap<>();

    @PostConstruct
    public void init() {
        for (String t : ALLOWED_TABLES) {
            try {
                schemaCache.put(t, loadColumns(t));
                rowCountCache.put(t, jdbc.queryForObject("SELECT COUNT(*) FROM " + t, Long.class));
            } catch (Exception e) {
                log.warn("skip table {}: {}", t, e.getMessage());
            }
        }
        log.info("allowed tables loaded: {}", schemaCache.size());
    }

    private List<ColumnInfo> loadColumns(String table) throws SQLException {
        List<ColumnInfo> cols = new ArrayList<>();
        Set<String> pkCols = new HashSet<>();
        try (Connection conn = dataSource.getConnection()) {
            DatabaseMetaData md = conn.getMetaData();
            String schema = conn.getSchema();
            try (ResultSet pk = md.getPrimaryKeys(null, schema, table)) {
                while (pk.next()) pkCols.add(pk.getString("COLUMN_NAME"));
            }
            try (ResultSet rs = md.getColumns(null, schema, table, null)) {
                while (rs.next()) {
                    cols.add(new ColumnInfo(
                            rs.getString("COLUMN_NAME"),
                            rs.getString("TYPE_NAME"),
                            rs.getInt("COLUMN_SIZE"),
                            "YES".equalsIgnoreCase(rs.getString("IS_NULLABLE")),
                            pkCols.contains(rs.getString("COLUMN_NAME"))
                    ));
                }
            }
        }
        return cols;
    }

    public List<Map<String, Object>> listTables() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (String t : new ArrayList<>(ALLOWED_TABLES)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", t);
            m.put("label", TABLE_LABELS.getOrDefault(t, t));
            m.put("rows", rowCountCache.getOrDefault(t, 0L));
            m.put("columns", schemaCache.getOrDefault(t, List.of()).size());
            out.add(m);
        }
        return out;
    }

    public List<ColumnInfo> getSchema(String table) {
        validateTable(table);
        return schemaCache.get(table);
    }

    public Map<String, Object> pageQuery(String table, TableQueryDTO dto) {
        validateTable(table);
        List<ColumnInfo> cols = schemaCache.get(table);
        List<String> colNames = cols.stream().map(ColumnInfo::getName).toList();

        StringBuilder sql = new StringBuilder("SELECT ");
        sql.append(String.join(", ", colNames));
        sql.append(" FROM ").append(table);

        List<Object> args = new ArrayList<>();
        String keyword = dto.getKeyword();
        if (keyword != null && !keyword.isBlank()) {
            List<String> stringCols = new ArrayList<>();
            for (ColumnInfo c : cols) {
                if (isStringType(c.getTypeName())) stringCols.add(c.getName());
            }
            if (!stringCols.isEmpty()) {
                sql.append(" WHERE ");
                sql.append(String.join(" LIKE ? OR ", stringCols)).append(" LIKE ?");
                String like = "%" + keyword + "%";
                for (int i = 0; i < stringCols.size(); i++) args.add(like);
            }
        }

        StringBuilder countSql = new StringBuilder("SELECT COUNT(*) FROM ").append(table);
        List<Object> countArgs = new ArrayList<>(args);
        if (keyword != null && !keyword.isBlank()) {
            int whereIdx = sql.indexOf(" WHERE ");
            if (whereIdx >= 0) countSql.append(sql.substring(whereIdx));
        }

        long total;
        try {
            total = jdbc.queryForObject(countSql.toString(), Long.class, countArgs.toArray());
        } catch (DataAccessException e) {
            log.warn("count fail {}: {}", table, e.getMessage());
            total = 0;
        }

        int page = dto.getPage() != null ? dto.getPage() : 1;
        int size = dto.getSize() != null ? dto.getSize() : 20;
        int offset = (page - 1) * size;

        sql.append(" LIMIT ? OFFSET ?");
        args.add(size);
        args.add(offset);

        List<Map<String, Object>> rows = jdbc.queryForList(sql.toString(), args.toArray());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("table", table);
        result.put("columns", cols);
        result.put("rows", rows);
        result.put("total", total);
        result.put("page", page);
        result.put("size", size);
        return result;
    }

    public List<Map<String, Object>> export(String table, Integer limit) {
        validateTable(table);
        int n = (limit == null || limit <= 0) ? MAX_EXPORT_ROWS : Math.min(limit, MAX_EXPORT_ROWS);
        List<ColumnInfo> cols = schemaCache.get(table);
        String sql = "SELECT " + String.join(", ", cols.stream().map(ColumnInfo::getName).toList())
                + " FROM " + table + " LIMIT ?";
        return jdbc.queryForList(sql, n);
    }

    public void validateTable(String table) {
        if (table == null || !ALLOWED_TABLES.contains(table)) {
            throw new IllegalArgumentException("table not in whitelist: " + table);
        }
        if (!table.matches("[a-zA-Z_][a-zA-Z0-9_]*")) {
            throw new IllegalArgumentException("illegal table name: " + table);
        }
    }

    private boolean isStringType(String typeName) {
        if (typeName == null) return false;
        String t = typeName.toUpperCase();
        return t.contains("CHAR") || t.contains("TEXT") || t.contains("CLOB") || t.contains("VARCHAR");
    }

    public int maxExportRows() {
        return MAX_EXPORT_ROWS;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ColumnInfo {
        private String name;
        private String typeName;
        private int size;
        private boolean nullable;
        private boolean primaryKey;
    }
}
