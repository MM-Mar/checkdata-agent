package com.checkdata.agent.sys.service;

import cn.dev33.satoken.stp.StpUtil;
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

    private static final Map<String, Set<String>> SENSITIVE_COLUMNS = Map.ofEntries(
            Map.entry("customer", Set.of("email")),
            Map.entry("address", Set.of("phone")),
            Map.entry("staff", Set.of("email", "password")),
            Map.entry("payment", Set.of("amount")),
            Map.entry("film", Set.of("replacement_cost"))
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
    private final Map<String, Map<String, DataTablePerm>> rolePermCache = new LinkedHashMap<>();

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
        loadPermCache();
        log.info("allowed tables: {}, perm roles: {}", schemaCache.size(), rolePermCache.size());
    }

    private void loadPermCache() {
        rolePermCache.clear();
        try {
            String sql = "SELECT role_code, table_name, can_query, can_export FROM sys_data_table_permission";
            jdbc.query(sql, rs -> {
                String role = rs.getString("role_code");
                String table = rs.getString("table_name");
                boolean q = rs.getBoolean("can_query");
                boolean e = rs.getBoolean("can_export");
                rolePermCache.computeIfAbsent(role, k -> new LinkedHashMap<>())
                        .put(table, new DataTablePerm(q, e));
            });
        } catch (Exception ex) {
            log.warn("load sys_data_table_permission fail: {}", ex.getMessage());
        }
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
                            pkCols.contains(rs.getString("COLUMN_NAME")),
                            SENSITIVE_COLUMNS.getOrDefault(table, Set.of()).contains(rs.getString("COLUMN_NAME"))
                    ));
                }
            }
        }
        return cols;
    }

    public List<Map<String, Object>> listTables() {
        List<String> visible = visibleTablesForCurrentUser();
        List<Map<String, Object>> out = new ArrayList<>();
        for (String t : visible) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", t);
            m.put("label", TABLE_LABELS.getOrDefault(t, t));
            m.put("rows", rowCountCache.getOrDefault(t, 0L));
            m.put("columns", schemaCache.getOrDefault(t, List.of()).size());
            m.put("canExport", canExport(t));
            out.add(m);
        }
        return out;
    }

    private List<String> visibleTablesForCurrentUser() {
        List<String> userRoles = currentRoleCodes();
        List<String> visible = new ArrayList<>();
        for (String t : ALLOWED_TABLES) {
            if (tableAllowedForRoles(t, userRoles, true)) visible.add(t);
        }
        return visible;
    }

    private boolean canQuery(String table) {
        return tableAllowedForRoles(table, currentRoleCodes(), true);
    }

    private boolean canExport(String table) {
        return tableAllowedForRoles(table, currentRoleCodes(), false);
    }

    private boolean tableAllowedForRoles(String table, List<String> roles, boolean query) {
        if (roles.isEmpty()) return false;
        for (String role : roles) {
            Map<String, DataTablePerm> perms = rolePermCache.get(role);
            if (perms == null) continue;
            DataTablePerm p = perms.get(table);
            if (p == null) continue;
            if (query ? p.canQuery : p.canExport) return true;
        }
        return false;
    }

    private List<String> currentRoleCodes() {
        try {
            return StpUtil.getRoleList();
        } catch (Exception e) {
            return List.of();
        }
    }

    public List<ColumnInfo> getSchema(String table) {
        validateTable(table);
        if (!canQuery(table)) {
            throw new SecurityException("no permission to query table: " + table);
        }
        return schemaCache.get(table);
    }

    public Map<String, Object> pageQuery(String table, TableQueryDTO dto) {
        validateTable(table);
        if (!canQuery(table)) {
            throw new SecurityException("no permission to query table: " + table);
        }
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
        result.put("rows", maskRowsIfNeeded(table, rows));
        result.put("total", total);
        result.put("page", page);
        result.put("size", size);
        return result;
    }

    public List<Map<String, Object>> export(String table, Integer limit) {
        validateTable(table);
        if (!canExport(table)) {
            throw new SecurityException("no permission to export table: " + table);
        }
        int n = (limit == null || limit <= 0) ? MAX_EXPORT_ROWS : Math.min(limit, MAX_EXPORT_ROWS);
        List<ColumnInfo> cols = schemaCache.get(table);
        String sql = "SELECT " + String.join(", ", cols.stream().map(ColumnInfo::getName).toList())
                + " FROM " + table + " LIMIT ?";
        List<Map<String, Object>> rows = jdbc.queryForList(sql, n);
        return maskRowsIfNeeded(table, rows);
    }

    public void validateTable(String table) {
        if (table == null || !ALLOWED_TABLES.contains(table)) {
            throw new IllegalArgumentException("table not in whitelist: " + table);
        }
        if (!table.matches("[a-zA-Z_][a-zA-Z0-9_]*")) {
            throw new IllegalArgumentException("illegal table name: " + table);
        }
    }

    private boolean isAdminRole() {
        try {
            return StpUtil.getRoleList().contains("admin");
        } catch (Exception e) {
            return false;
        }
    }

    private boolean isSensitive(String table, String column) {
        Set<String> cols = SENSITIVE_COLUMNS.get(table);
        return cols != null && cols.contains(column);
    }

    private Object maskValue(String column, Object value) {
        if (value == null) return null;
        if (value instanceof String s) {
            if (s.contains("@")) {
                int at = s.indexOf('@');
                String prefix = s.charAt(0) + "***";
                return prefix + s.substring(at);
            }
            if (s.length() >= 7) {
                return s.substring(0, 3) + "****" + s.substring(s.length() - 4);
            }
            return "****";
        }
        return "****";
    }

    private List<Map<String, Object>> maskRowsIfNeeded(String table, List<Map<String, Object>> rows) {
        if (isAdminRole()) return rows;
        if (SENSITIVE_COLUMNS.getOrDefault(table, Set.of()).isEmpty()) return rows;
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> masked = new LinkedHashMap<>();
            for (Map.Entry<String, Object> e : row.entrySet()) {
                if (isSensitive(table, e.getKey())) {
                    masked.put(e.getKey(), maskValue(e.getKey(), e.getValue()));
                } else {
                    masked.put(e.getKey(), e.getValue());
                }
            }
            out.add(masked);
        }
        return out;
    }

    private boolean isStringType(String typeName) {
        if (typeName == null) return false;
        String t = typeName.toUpperCase();
        return t.contains("CHAR") || t.contains("TEXT") || t.contains("CLOB") || t.contains("VARCHAR");
    }

    public int maxExportRows() {
        return MAX_EXPORT_ROWS;
    }

    private void requireAdmin() {
        try {
            StpUtil.checkRole("admin");
        } catch (Exception e) {
            throw new SecurityException("admin required");
        }
    }

    private List<String> whitelistColumns(String table, Map<String, Object> data, boolean excludePk) {
        Map<String, Boolean> valid = new LinkedHashMap<>();
        for (ColumnInfo c : schemaCache.getOrDefault(table, List.of())) {
            valid.put(c.getName(), c.isPrimaryKey());
        }
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, Object> e : data.entrySet()) {
            if (!valid.containsKey(e.getKey())) {
                throw new IllegalArgumentException("illegal column: " + e.getKey());
            }
            if (excludePk && valid.get(e.getKey())) continue;
            out.add(e.getKey());
        }
        return out;
    }

    private ColumnInfo pkColumn(String table) {
        for (ColumnInfo c : schemaCache.getOrDefault(table, List.of())) {
            if (c.isPrimaryKey()) return c;
        }
        return null;
    }

    public Map<String, Object> insertRow(String table, Map<String, Object> data) {
        validateTable(table);
        requireAdmin();
        List<String> cols = whitelistColumns(table, data, true);
        if (cols.isEmpty()) throw new IllegalArgumentException("no valid columns to insert");
        List<Object> args = new ArrayList<>();
        StringBuilder sql = new StringBuilder("INSERT INTO ").append(table).append(" (");
        sql.append(String.join(", ", cols)).append(") VALUES (");
        for (int i = 0; i < cols.size(); i++) {
            if (i > 0) sql.append(", ");
            sql.append("?");
            args.add(data.get(cols.get(i)));
        }
        sql.append(")");
        int n = jdbc.update(sql.toString(), args.toArray());
        if (n == 0) throw new RuntimeException("insert failed");
        ColumnInfo pk = pkColumn(table);
        Map<String, Object> row = new LinkedHashMap<>(data);
        if (pk != null) {
            try {
                Object id = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
                row.put(pk.getName(), id);
            } catch (Exception ignore) {}
        }
        return row;
    }

    public Map<String, Object> updateRow(String table, Map<String, Object> data, Object pkValue) {
        validateTable(table);
        requireAdmin();
        ColumnInfo pk = pkColumn(table);
        if (pk == null) throw new IllegalArgumentException("table has no primary key");
        List<String> cols = whitelistColumns(table, data, true);
        if (cols.isEmpty()) throw new IllegalArgumentException("no valid columns to update");
        List<Object> args = new ArrayList<>();
        StringBuilder sql = new StringBuilder("UPDATE ").append(table).append(" SET ");
        for (int i = 0; i < cols.size(); i++) {
            if (i > 0) sql.append(", ");
            sql.append(cols.get(i)).append(" = ?");
            args.add(data.get(cols.get(i)));
        }
        sql.append(" WHERE ").append(pk.getName()).append(" = ?");
        args.add(pkValue);
        int n = jdbc.update(sql.toString(), args.toArray());
        if (n == 0) throw new IllegalArgumentException("row not found: " + pk.getName() + "=" + pkValue);
        return jdbc.queryForMap("SELECT * FROM " + table + " WHERE " + pk.getName() + " = ?", pkValue);
    }

    public void deleteRow(String table, Object pkValue) {
        validateTable(table);
        requireAdmin();
        ColumnInfo pk = pkColumn(table);
        if (pk == null) throw new IllegalArgumentException("table has no primary key");
        int n = jdbc.update("DELETE FROM " + table + " WHERE " + pk.getName() + " = ?", pkValue);
        if (n == 0) throw new IllegalArgumentException("row not found: " + pk.getName() + "=" + pkValue);
    }

    public int importCsv(String table, byte[] csvBytes) {
        validateTable(table);
        requireAdmin();
        String csv = new String(csvBytes, java.nio.charset.StandardCharsets.UTF_8);
        if (csv.startsWith("\uFEFF")) csv = csv.substring(1);
        String[] lines = csv.split("\\r?\\n");
        if (lines.length < 2) throw new IllegalArgumentException("CSV empty or no data rows");

        List<String> headers = parseCsvLine(lines[0]);
        Set<String> validCols = new LinkedHashSet<>();
        Set<String> pkCols = new LinkedHashSet<>();
        for (ColumnInfo c : schemaCache.getOrDefault(table, List.of())) {
            validCols.add(c.getName());
            if (c.isPrimaryKey()) pkCols.add(c.getName());
        }
        List<String> importCols = new ArrayList<>();
        for (String h : headers) {
            String col = h.trim();
            if (!validCols.contains(col)) throw new IllegalArgumentException("unknown column in CSV: " + col);
            if (pkCols.contains(col)) continue;
            importCols.add(col);
        }
        if (importCols.isEmpty()) throw new IllegalArgumentException("no valid columns to import");

        int imported = 0;
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.isEmpty()) continue;
            List<String> values = parseCsvLine(line);
            if (values.size() < headers.size()) {
                while (values.size() < headers.size()) values.add("");
            }
            Map<String, Object> data = new LinkedHashMap<>();
            for (int j = 0; j < headers.size() && j < values.size(); j++) {
                String col = headers.get(j).trim();
                if (pkCols.contains(col)) continue;
                data.put(col, values.get(j).trim());
            }
            try {
                Map<String, Object> insertData = new LinkedHashMap<>();
                for (String col : importCols) {
                    insertData.put(col, convertValue(table, col, data.get(col)));
                }
                insertRowInternal(table, insertData);
                imported++;
            } catch (Exception e) {
                log.warn("import row {} fail: {}", i + 1, e.getMessage());
            }
        }
        return imported;
    }

    private List<String> parseCsvLine(String line) {
        List<String> result = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < line.length() && line.charAt(i + 1) == '"') {
                        sb.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    sb.append(c);
                }
            } else {
                if (c == '"') {
                    inQuotes = true;
                } else if (c == ',') {
                    result.add(sb.toString());
                    sb.setLength(0);
                } else {
                    sb.append(c);
                }
            }
        }
        result.add(sb.toString());
        return result;
    }

    private Object convertValue(String table, String column, String raw) {
        if (raw == null || raw.isEmpty()) return null;
        ColumnInfo ci = null;
        for (ColumnInfo c : schemaCache.getOrDefault(table, List.of())) {
            if (c.getName().equals(column)) { ci = c; break; }
        }
        if (ci == null) return raw;
        String tn = (ci.getTypeName() || "").toUpperCase();
        if (tn.contains("INT") || tn.contains("BIGINT") || tn.contains("SMALLINT") || tn.contains("TINYINT")) {
            try { return Long.parseLong(raw); } catch (Exception e) { try { return Integer.parseInt(raw); } catch (Exception ignore) {} }
        }
        if (tn.contains("DECIMAL") || tn.contains("FLOAT") || tn.contains("DOUBLE") || tn.contains("NUMERIC")) {
            try { return Double.parseDouble(raw); } catch (Exception ignore) {}
        }
        if (tn.contains("BOOL") || tn.contains("BIT")) {
            return "true".equalsIgnoreCase(raw) || "1".equals(raw) || "yes".equalsIgnoreCase(raw);
        }
        return raw;
    }

    private void insertRowInternal(String table, Map<String, Object> data) {
        List<String> cols = new ArrayList<>(data.keySet());
        List<Object> args = new ArrayList<>();
        StringBuilder sql = new StringBuilder("INSERT INTO ").append(table).append(" (");
        sql.append(String.join(", ", cols)).append(") VALUES (");
        for (int i = 0; i < cols.size(); i++) {
            if (i > 0) sql.append(", ");
            sql.append("?");
            args.add(data.get(cols.get(i)));
        }
        sql.append(")");
        jdbc.update(sql.toString(), args.toArray());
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
        private boolean sensitive;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class DataTablePerm {
        private boolean canQuery;
        private boolean canExport;
    }
}