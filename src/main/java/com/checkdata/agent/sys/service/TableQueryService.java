package com.checkdata.agent.sys.service;

import cn.dev33.satoken.stp.StpUtil;
import com.checkdata.agent.sys.dto.TableQueryDTO;
import jakarta.annotation.PostConstruct;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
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
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import com.checkdata.agent.common.datascope.DataScopeContext;
import com.checkdata.agent.common.datascope.DataScopeResolver;
import com.checkdata.agent.service.DataScopeRewriter;
import com.checkdata.agent.service.DataScopeRewriter.RewriteException;
import java.util.Set;

@Slf4j
@Service
public class TableQueryService {

    private static final int MAX_EXPORT_ROWS = 50000;
    private static final Set<String> ALLOWED_TABLES = Set.of(
            "actor", "address", "category", "city", "country",
            "customer", "film", "film_actor", "film_category", "film_text",
            "inventory", "language", "payment", "rental"
    );

    private static final Map<String, String> TABLE_LABELS = Map.ofEntries(
            Map.entry("actor", "演员"),
            Map.entry("address", "地址"),
            Map.entry("category", "分类"),
            Map.entry("city", "城市"),
            Map.entry("country", "国家"),
            Map.entry("customer", "客户"),
            Map.entry("film", "影片"),
            Map.entry("film_actor", "影片-演员关联"),
            Map.entry("film_category", "影片-分类关联"),
            Map.entry("film_text", "影片文本"),
            Map.entry("inventory", "库存"),
            Map.entry("language", "语言"),
            Map.entry("payment", "支付订单"),
            Map.entry("rental", "租赁记录")
    );

    private static final Map<String, Map<String, String>> COLUMN_LABELS = Map.ofEntries(
            Map.entry("actor", Map.ofEntries(
                    Map.entry("actor_id", "演员编号"), Map.entry("first_name", "姓"), Map.entry("last_name", "名"),
                    Map.entry("last_update", "更新时间")
            )),
            Map.entry("address", Map.ofEntries(
                    Map.entry("address_id", "地址编号"), Map.entry("address", "详细地址"), Map.entry("address2", "地址2"),
                    Map.entry("district", "区域"), Map.entry("city_id", "城市编号"), Map.entry("postal_code", "邮编"),
                    Map.entry("phone", "电话"), Map.entry("last_update", "更新时间")
            )),
            Map.entry("category", Map.ofEntries(
                    Map.entry("category_id", "分类编号"), Map.entry("name", "分类名称"), Map.entry("last_update", "更新时间")
            )),
            Map.entry("city", Map.ofEntries(
                    Map.entry("city_id", "城市编号"), Map.entry("city", "城市名称"), Map.entry("country_id", "国家编号"),
                    Map.entry("last_update", "更新时间")
            )),
            Map.entry("country", Map.ofEntries(
                    Map.entry("country_id", "国家编号"), Map.entry("country", "国家名称"), Map.entry("last_update", "更新时间")
            )),
            Map.entry("customer", Map.ofEntries(
                    Map.entry("customer_id", "客户编号"),
                    Map.entry("first_name", "姓"), Map.entry("last_name", "名"),
                    Map.entry("email", "邮箱"), Map.entry("address_id", "地址编号"),
                    Map.entry("active", "活跃状态"), Map.entry("create_date", "创建时间"),
                    Map.entry("last_update", "更新时间")
            )),
            Map.entry("film", Map.ofEntries(
                    Map.entry("film_id", "影片编号"), Map.entry("title", "片名"), Map.entry("description", "简介"),
                    Map.entry("release_year", "上映年份"), Map.entry("language_id", "语言编号"),
                    Map.entry("original_language_id", "原始语言编号"), Map.entry("rental_duration", "租赁期(天)"),
                    Map.entry("rental_rate", "租赁费率"), Map.entry("length", "时长(分钟)"),
                    Map.entry("replacement_cost", "重制片成本"), Map.entry("rating", "分级"),
                    Map.entry("special_features", "特色标签"), Map.entry("last_update", "更新时间")
            )),
            Map.entry("film_actor", Map.ofEntries(
                    Map.entry("actor_id", "演员编号"), Map.entry("film_id", "影片编号"), Map.entry("last_update", "更新时间")
            )),
            Map.entry("film_category", Map.ofEntries(
                    Map.entry("film_id", "影片编号"), Map.entry("category_id", "分类编号"), Map.entry("last_update", "更新时间")
            )),
            Map.entry("film_text", Map.ofEntries(
                    Map.entry("film_id", "影片编号"), Map.entry("title", "片名"), Map.entry("description", "简介")
            )),
            Map.entry("inventory", Map.ofEntries(
                    Map.entry("inventory_id", "库存编号"), Map.entry("film_id", "影片编号"),
                    Map.entry("store_id", "门店编号"), Map.entry("last_update", "更新时间")
            )),
            Map.entry("language", Map.ofEntries(
                    Map.entry("language_id", "语言编号"), Map.entry("name", "语言名称"), Map.entry("last_update", "更新时间")
            )),
            Map.entry("payment", Map.ofEntries(
                    Map.entry("payment_id", "支付编号"), Map.entry("customer_id", "客户编号"),
                    Map.entry("rental_id", "租赁编号"),
                    Map.entry("amount", "金额"), Map.entry("payment_date", "支付时间"),
                    Map.entry("user_id", "操作人"), Map.entry("dept_id", "所属部门"),
                    Map.entry("last_update", "更新时间")
            )),
            Map.entry("rental", Map.ofEntries(
                    Map.entry("rental_id", "租赁编号"), Map.entry("rental_date", "租赁时间"),
                    Map.entry("inventory_id", "库存编号"), Map.entry("customer_id", "客户编号"),
                    Map.entry("return_date", "归还时间"),
                    Map.entry("user_id", "操作人"), Map.entry("dept_id", "所属部门"),
                    Map.entry("last_update", "更新时间")
            ))
    );

    private static final Map<String, Set<String>> SENSITIVE_COLUMNS = Map.ofEntries(
            Map.entry("customer", Set.of("email")),
            Map.entry("address", Set.of("phone")),
            Map.entry("payment", Set.of("amount"))
    );
    private static final Map<String, Set<String>> BUSINESS_VIEW_FIELDS = Map.ofEntries(
            Map.entry("film", Set.of("film_id", "title", "description", "release_year", "rating", "length", "rental_rate", "stock_count")),
            Map.entry("rental", Set.of("rental_id", "customer_id", "customer_name", "inventory_id", "film_title", "rental_date", "return_date", "status", "overdue_days")),
            Map.entry("customer", Set.of("customer_id", "address_id", "first_name", "last_name", "email", "active", "city")),
            Map.entry("payment", Set.of("payment_id", "customer_id", "customer_name", "amount", "payment_date", "film_title")),
            Map.entry("inventory", Set.of("inventory_id", "film_id", "film_title", "store_id")),
            Map.entry("actor", Set.of("actor_id", "first_name", "last_name")),
            Map.entry("address", Set.of("address_id", "address", "district", "city_id", "city", "phone")),
            Map.entry("city", Set.of("city_id", "city", "country_id")),
            Map.entry("country", Set.of("country_id", "country")),
            Map.entry("category", Set.of("category_id", "name")),
            Map.entry("language", Set.of("language_id", "name")),
            Map.entry("film_actor", Set.of("actor_id", "film_id")),
            Map.entry("film_category", Set.of("film_id", "category_id")),
            Map.entry("film_text", Set.of("film_id", "title", "description")),
            Map.entry("store", Set.of("store_id", "address_id")),
            Map.entry("staff", Set.of("staff_id", "first_name", "last_name", "store_id", "active"))
    );

    private static final Map<String, String> ENRICH_COLUMN_LABELS = Map.ofEntries(
            Map.entry("stock_count", "库存数量"),
            Map.entry("status", "租赁状态"),
            Map.entry("overdue_days", "超期天数"),
            Map.entry("customer_name", "客户姓名"),
            Map.entry("film_title", "影片名称"),
            Map.entry("city", "所在城市")
    );

    /**
     * 关键字搜索的 enrich 子查询条件：key=主表列名（必须真实存在），value=子查询 SQL（含 1 个 ? 占位）。
     * payment/rental 原始列无字符串类型，靠这里让"客户姓名/影片名"可搜索。
     */
    private static final Map<String, Map<String, String>> ENRICH_KEYWORD_CONDITIONS = Map.ofEntries(
            Map.entry("payment", Map.ofEntries(
                    Map.entry("customer_id", "SELECT customer_id FROM customer WHERE CONCAT(first_name, ' ', last_name) LIKE ?"),
                    Map.entry("rental_id", "SELECT r.rental_id FROM rental r JOIN inventory i ON r.inventory_id = i.inventory_id JOIN film f ON i.film_id = f.film_id WHERE f.title LIKE ?"))),
            Map.entry("rental", Map.ofEntries(
                    Map.entry("customer_id", "SELECT customer_id FROM customer WHERE CONCAT(first_name, ' ', last_name) LIKE ?"),
                    Map.entry("inventory_id", "SELECT i.inventory_id FROM inventory i JOIN film f ON i.film_id = f.film_id WHERE f.title LIKE ?"))),
            Map.entry("customer", Map.ofEntries(
                    Map.entry("address_id", "SELECT a.address_id FROM address a JOIN city c ON a.city_id = c.city_id WHERE c.city LIKE ?"))),
            Map.entry("address", Map.ofEntries(
                    Map.entry("city_id", "SELECT city_id FROM city WHERE city LIKE ?"))),
            Map.entry("inventory", Map.ofEntries(
                    Map.entry("film_id", "SELECT film_id FROM film WHERE title LIKE ?")))
    );

    private final JdbcTemplate jdbc;
    private final DataSource dataSource;
    private final DataScopeRewriter dataScopeRewriter;
    private final DataScopeResolver dataScopeResolver;

    /**
     * 业务数据快照日（application.yml data-admin.snapshot-date）。
     * 快照日之前的历史租赁按快照日计算超期（而非 NOW()），之后的按当前时间。
     */
    @Value("${data-admin.snapshot-date:2006-02-14}")
    private String snapshotDate;
    private java.time.LocalDateTime snapshotDateTime;

    public TableQueryService(
            @Qualifier("jdbcTemplate") JdbcTemplate jdbc,
            DataSource dataSource,
            DataScopeRewriter dataScopeRewriter,
            DataScopeResolver dataScopeResolver) {
        this.jdbc = jdbc;
        this.dataSource = dataSource;
        this.dataScopeRewriter = dataScopeRewriter;
        this.dataScopeResolver = dataScopeResolver;
    }

    private String rewriteWithScope(String sql) {
        if (!StpUtil.isLogin()) return sql;
        try {
            Long userId = StpUtil.getLoginIdAsLong();
            DataScopeContext ctx = dataScopeResolver.resolve(userId);
            return dataScopeRewriter.rewrite(sql, ctx);
        } catch (RewriteException e) {
            log.warn("[dataScope] rewrite denied: {}", e.getMessage());
            int whereIdx = sql.toUpperCase().indexOf(" WHERE ");
            if (whereIdx >= 0) {
                return sql + " AND 1=0";
            } else {
                return sql + " WHERE 1=0";
            }
        } catch (Exception e) {
            log.warn("[dataScope] rewrite fail: {}", e.getMessage());
            return sql;
        }
    }

    private final Map<String, List<ColumnInfo>> schemaCache = new LinkedHashMap<>();
    private final Map<String, Long> rowCountCache = new LinkedHashMap<>();
    private final Map<String, Map<String, DataTablePerm>> rolePermCache = new LinkedHashMap<>();

    @PostConstruct
    public void init() {
        try {
            snapshotDateTime = java.time.LocalDate.parse(snapshotDate).atTime(23, 59, 59);
        } catch (Exception e) {
            log.warn("invalid data-admin.snapshot-date: {}, fallback 2006-02-14", snapshotDate);
            snapshotDateTime = java.time.LocalDate.parse("2006-02-14").atTime(23, 59, 59);
        }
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
                    String colName = rs.getString("COLUMN_NAME");
                    String colLabel = COLUMN_LABELS.getOrDefault(table, Map.of()).getOrDefault(colName, colName);
                    String typeName = rs.getString("TYPE_NAME");
                    boolean isPk = pkCols.contains(colName);
                    boolean editable = !isPk && !NON_EDITABLE_COLUMNS.contains(colName);
                    String displayHint = computeDisplayHint(typeName, colName);
                    cols.add(new ColumnInfo(
                            colName,
                            colLabel,
                            typeName,
                            rs.getInt("COLUMN_SIZE"),
                            "YES".equalsIgnoreCase(rs.getString("IS_NULLABLE")),
                            isPk,
                            SENSITIVE_COLUMNS.getOrDefault(table, Set.of()).contains(colName),
                            editable,
                            displayHint
                    ));
                }
            }
        }
        return cols;
    }

    public List<Map<String, Object>> listTables() {
        List<String> visible = visibleTablesForCurrentUser();
        boolean admin = isAdminRole();
        List<Map<String, Object>> out = new ArrayList<>();
        for (String t : visible) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", t);
            m.put("label", TABLE_LABELS.getOrDefault(t, t));
            long fullRows = rowCountCache.getOrDefault(t, 0L);
            long visibleRows = fullRows;
            if (!admin) {
                // 按当前用户数据范围计算可见行数，与点击后实际看到的一致
                try {
                    Long c = jdbc.queryForObject(rewriteWithScope("SELECT COUNT(*) FROM " + t), Long.class);
                    visibleRows = c == null ? 0L : c;
                } catch (Exception e) {
                    log.warn("visible count fail {}: {}", t, e.getMessage());
                    visibleRows = 0L;
                }
            }
            m.put("rows", visibleRows);
            m.put("totalRows", fullRows);
            m.put("columns", schemaCache.getOrDefault(t, List.of()).size());
            m.put("canQuery", true);
            m.put("canExport", admin || canExport(t));
            m.put("canCreate", admin);
            m.put("canUpdate", admin);
            m.put("canDelete", admin);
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
            String like = "%" + keyword + "%";
            List<String> conds = new ArrayList<>();
            List<String> stringCols = filterKeywordColsForRole(table, cols);
            for (String c : stringCols) {
                conds.add(c + " LIKE ?");
                args.add(like);
            }
            // enrich 列（客户姓名/影片名/城市）也参与搜索：payment/rental 原始列无字符串类型，
            // 此前非管理员搜索关键字静默失效。子查询走权限改写（SELF 下 inventory 子查询被拦
            // 空属预期，customer 不受限可正常命中）。
            Map<String, String> enrichConds = ENRICH_KEYWORD_CONDITIONS.get(table);
            if (enrichConds != null) {
                for (Map.Entry<String, String> e : enrichConds.entrySet()) {
                    if (colNames.contains(e.getKey())) {
                        conds.add(e.getKey() + " IN (" + e.getValue() + ")");
                        args.add(like);
                    }
                }
            }
            if (!conds.isEmpty()) {
                sql.append(" WHERE (").append(String.join(" OR ", conds)).append(")");
            }
        }

        StringBuilder countSql = new StringBuilder("SELECT COUNT(*) FROM ").append(table);
        List<Object> countArgs = new ArrayList<>(args);
        if (keyword != null && !keyword.isBlank()) {
            int whereIdx = sql.indexOf(" WHERE ");
            if (whereIdx >= 0) countSql.append(sql.substring(whereIdx));
        }

        String rewrittenCountSql = rewriteWithScope(countSql.toString());
        long total;
        try {
            total = jdbc.queryForObject(rewrittenCountSql, Long.class, countArgs.toArray());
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

        String rewrittenSql = rewriteWithScope(sql.toString());
        List<Map<String, Object>> rows = jdbc.queryForList(rewrittenSql, args.toArray());

        List<Map<String, Object>> enriched = enrichRows(table, rows);
        List<Map<String, Object>> masked = maskRowsIfNeeded(table, enriched);
        List<Map<String, Object>> businessFiltered = filterBusinessRows(table, masked);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("table", table);
        result.put("columns", filterBusinessColumns(table, cols, businessFiltered));
        result.put("rows", formatRows(businessFiltered));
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
        String baseSql = "SELECT " + String.join(", ", cols.stream().map(ColumnInfo::getName).toList())
                + " FROM " + table + " LIMIT ?";
        String sql = rewriteWithScope(baseSql);
        List<Map<String, Object>> rows = jdbc.queryForList(sql, n);
        List<Map<String, Object>> enriched = enrichRows(table, rows);
        List<Map<String, Object>> masked = maskRowsIfNeeded(table, enriched);
        return filterBusinessRows(table, masked);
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

    private boolean isMarketRole() {
        try {
            return StpUtil.getRoleList().contains("market_staff");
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
        // market_staff 选品定价需要 payment.amount 真实金额（规则见 sys_data_table_permission 与 DATA_ADMIN_OPTIMIZE_PLAN D1）
        if ("payment".equals(table) && isMarketRole()) return rows;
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
    private List<Map<String, Object>> enrichRows(String table, List<Map<String, Object>> rows) {
        if (rows == null || rows.isEmpty()) return rows;
        switch (table) {
            case "film" -> enrichFilm(rows);
            case "rental" -> enrichRental(rows);
            case "customer" -> enrichCustomer(rows);
            case "payment" -> enrichPayment(rows);
            case "inventory" -> enrichInventory(rows);
            case "address" -> enrichAddress(rows);
            default -> {}
        }
        return rows;
    }

    private void enrichFilm(List<Map<String, Object>> rows) {
        Set<Object> filmIds = new LinkedHashSet<>();
        for (Map<String, Object> r : rows) if (r.get("film_id") != null) filmIds.add(r.get("film_id"));
        if (filmIds.isEmpty()) return;
        Map<Object, Long> stockMap = new HashMap<>();
        try {
            String placeholders = String.join(",", java.util.Collections.nCopies(filmIds.size(), "?"));
            List<Map<String, Object>> stockRows = jdbc.queryForList(
                "SELECT film_id, COUNT(*) AS cnt FROM inventory WHERE film_id IN (" + placeholders + ") GROUP BY film_id",
                filmIds.toArray());
            for (Map<String, Object> sr : stockRows) {
                stockMap.put(sr.get("film_id"), ((Number) sr.get("cnt")).longValue());
            }
        } catch (Exception ignore) {}
        for (Map<String, Object> r : rows) {
            Object fid = r.get("film_id");
            r.put("stock_count", stockMap.getOrDefault(fid, 0L));
        }
    }

    private void enrichRental(List<Map<String, Object>> rows) {
        Set<Object> rentalIds = new LinkedHashSet<>();
        Set<Object> customerIds = new LinkedHashSet<>();
        Set<Object> inventoryIds = new LinkedHashSet<>();
        for (Map<String, Object> r : rows) {
            if (r.get("rental_id") != null) rentalIds.add(r.get("rental_id"));
            if (r.get("customer_id") != null) customerIds.add(r.get("customer_id"));
            if (r.get("inventory_id") != null) inventoryIds.add(r.get("inventory_id"));
        }
        Map<Object, String> custMap = new HashMap<>();
        if (!customerIds.isEmpty()) {
            try {
                String ph = String.join(",", java.util.Collections.nCopies(customerIds.size(), "?"));
                List<Map<String, Object>> custRows = jdbc.queryForList(
                    "SELECT customer_id, first_name, last_name FROM customer WHERE customer_id IN (" + ph + ")",
                    customerIds.toArray());
                for (Map<String, Object> cr : custRows) {
                    custMap.put(cr.get("customer_id"), cr.get("first_name") + " " + cr.get("last_name"));
                }
            } catch (Exception ignore) {}
        }
        Map<Object, String> filmMap = new HashMap<>();
        Map<Object, Integer> filmDurMap = new HashMap<>();
        if (!inventoryIds.isEmpty()) {
            try {
                String ph = String.join(",", java.util.Collections.nCopies(inventoryIds.size(), "?"));
                List<Map<String, Object>> invRows = jdbc.queryForList(
                    "SELECT i.inventory_id, f.title, f.rental_duration FROM inventory i JOIN film f ON i.film_id=f.film_id WHERE i.inventory_id IN (" + ph + ")",
                    inventoryIds.toArray());
                for (Map<String, Object> ir : invRows) {
                    filmMap.put(ir.get("inventory_id"), String.valueOf(ir.get("title")));
                    if (ir.get("rental_duration") != null) {
                        filmDurMap.put(ir.get("inventory_id"), ((Number) ir.get("rental_duration")).intValue());
                    }
                }
            } catch (Exception ignore) {}
        }
        for (Map<String, Object> r : rows) {
            Object cid = r.get("customer_id");
            r.put("customer_name", custMap.getOrDefault(cid, ""));
            Object iid = r.get("inventory_id");
            r.put("film_title", filmMap.getOrDefault(iid, ""));
            Object rd = r.get("return_date");
            Object rentDate = r.get("rental_date");
            // 租赁期来自 film.rental_duration（rental 表本身没有该列，此前超期从未真正计算）
            Integer dur = filmDurMap.get(iid);
            if (rd == null) {
                r.put("status", "在租中");
                long overdue = 0;
                try {
                    if (rentDate != null && dur != null) {
                        java.time.LocalDateTime rent = toLocalDateTime(rentDate);
                        java.time.LocalDateTime deadline = rent.plusDays(dur);
                        // 历史行（快照日前）按快照日算超期，快照日后的行按当前时间算
                        java.time.LocalDateTime ref = rent.isBefore(snapshotDateTime) ? snapshotDateTime : java.time.LocalDateTime.now();
                        long daysBetween = java.time.temporal.ChronoUnit.DAYS.between(deadline, ref);
                        if (daysBetween > 0) {
                            overdue = daysBetween;
                            r.put("status", "超期 " + overdue + " 天");
                        }
                    }
                } catch (Exception ignore) {}
                r.put("overdue_days", overdue);
            } else {
                r.put("status", "已归还");
                r.put("overdue_days", 0);
            }
        }
    }

    private void enrichCustomer(List<Map<String, Object>> rows) {
        Set<Object> addrIds = new LinkedHashSet<>();
        for (Map<String, Object> r : rows) if (r.get("address_id") != null) addrIds.add(r.get("address_id"));
        if (addrIds.isEmpty()) return;
        Map<Object, Object[]> addrCityMap = new HashMap<>();
        try {
            String ph = String.join(",", java.util.Collections.nCopies(addrIds.size(), "?"));
            List<Map<String, Object>> addrRows = jdbc.queryForList(
                "SELECT address_id, city_id FROM address WHERE address_id IN (" + ph + ")",
                addrIds.toArray());
            Set<Object> cityIds = new LinkedHashSet<>();
            for (Map<String, Object> ar : addrRows) {
                addrCityMap.put(ar.get("address_id"), new Object[]{ar.get("city_id"), null});
                if (ar.get("city_id") != null) cityIds.add(ar.get("city_id"));
            }
            if (!cityIds.isEmpty()) {
                String ph2 = String.join(",", java.util.Collections.nCopies(cityIds.size(), "?"));
                List<Map<String, Object>> cityRows = jdbc.queryForList(
                    "SELECT city_id, city FROM city WHERE city_id IN (" + ph2 + ")",
                    cityIds.toArray());
                Map<Object, String> cityNameMap = new HashMap<>();
                for (Map<String, Object> cr : cityRows) cityNameMap.put(cr.get("city_id"), String.valueOf(cr.get("city")));
                for (Map.Entry<Object, Object[]> e : addrCityMap.entrySet()) {
                    e.getValue()[1] = cityNameMap.getOrDefault(e.getValue()[0], "");
                }
            }
        } catch (Exception ignore) {}
        for (Map<String, Object> r : rows) {
            Object aid = r.get("address_id");
            Object[] pair = addrCityMap.get(aid);
            r.put("city", pair != null && pair[1] != null ? pair[1] : "");
        }
    }

    private void enrichPayment(List<Map<String, Object>> rows) {
        Set<Object> rentalIds = new LinkedHashSet<>();
        Set<Object> customerIds = new LinkedHashSet<>();
        for (Map<String, Object> r : rows) {
            if (r.get("rental_id") != null) rentalIds.add(r.get("rental_id"));
            if (r.get("customer_id") != null) customerIds.add(r.get("customer_id"));
        }
        Map<Object, String> custMap = new HashMap<>();
        if (!customerIds.isEmpty()) {
            try {
                String ph = String.join(",", java.util.Collections.nCopies(customerIds.size(), "?"));
                List<Map<String, Object>> custRows = jdbc.queryForList(
                    "SELECT customer_id, first_name, last_name FROM customer WHERE customer_id IN (" + ph + ")",
                    customerIds.toArray());
                for (Map<String, Object> cr : custRows) {
                    custMap.put(cr.get("customer_id"), cr.get("first_name") + " " + cr.get("last_name"));
                }
            } catch (Exception ignore) {}
        }
        Map<Object, String> rentalFilmMap = new HashMap<>();
        if (!rentalIds.isEmpty()) {
            try {
                String ph = String.join(",", java.util.Collections.nCopies(rentalIds.size(), "?"));
                List<Map<String, Object>> rentalRows = jdbc.queryForList(
                    "SELECT r.rental_id, i.inventory_id FROM rental r JOIN inventory i ON r.inventory_id=i.inventory_id WHERE r.rental_id IN (" + ph + ")",
                    rentalIds.toArray());
                Set<Object> invIds = new LinkedHashSet<>();
                Map<Object, Object> rentalInvMap = new HashMap<>();
                for (Map<String, Object> rr : rentalRows) {
                    rentalInvMap.put(rr.get("rental_id"), rr.get("inventory_id"));
                    if (rr.get("inventory_id") != null) invIds.add(rr.get("inventory_id"));
                }
                if (!invIds.isEmpty()) {
                    String ph2 = String.join(",", java.util.Collections.nCopies(invIds.size(), "?"));
                    List<Map<String, Object>> filmRows = jdbc.queryForList(
                        "SELECT i.inventory_id, f.title FROM inventory i JOIN film f ON i.film_id=f.film_id WHERE i.inventory_id IN (" + ph2 + ")",
                        invIds.toArray());
                    Map<Object, String> invFilmMap = new HashMap<>();
                    for (Map<String, Object> fr : filmRows) invFilmMap.put(fr.get("inventory_id"), String.valueOf(fr.get("title")));
                    for (Map.Entry<Object, Object> e : rentalInvMap.entrySet()) {
                        rentalFilmMap.put(e.getKey(), invFilmMap.getOrDefault(e.getValue(), ""));
                    }
                }
            } catch (Exception ignore) {}
        }
        for (Map<String, Object> r : rows) {
            Object cid = r.get("customer_id");
            r.put("customer_name", custMap.getOrDefault(cid, ""));
            Object rid = r.get("rental_id");
            r.put("film_title", rentalFilmMap.getOrDefault(rid, ""));
        }
    }

    private void enrichInventory(List<Map<String, Object>> rows) {
        Set<Object> filmIds = new LinkedHashSet<>();
        for (Map<String, Object> r : rows) if (r.get("film_id") != null) filmIds.add(r.get("film_id"));
        if (filmIds.isEmpty()) return;
        Map<Object, String> filmMap = new HashMap<>();
        try {
            String ph = String.join(",", java.util.Collections.nCopies(filmIds.size(), "?"));
            List<Map<String, Object>> filmRows = jdbc.queryForList(
                "SELECT film_id, title FROM film WHERE film_id IN (" + ph + ")",
                filmIds.toArray());
            for (Map<String, Object> fr : filmRows) filmMap.put(fr.get("film_id"), String.valueOf(fr.get("title")));
        } catch (Exception ignore) {}
        for (Map<String, Object> r : rows) {
            r.put("film_title", filmMap.getOrDefault(r.get("film_id"), ""));
        }
    }

    private void enrichAddress(List<Map<String, Object>> rows) {
        Set<Object> cityIds = new LinkedHashSet<>();
        for (Map<String, Object> r : rows) if (r.get("city_id") != null) cityIds.add(r.get("city_id"));
        if (cityIds.isEmpty()) return;
        Map<Object, String> cityMap = new HashMap<>();
        try {
            String ph = String.join(",", java.util.Collections.nCopies(cityIds.size(), "?"));
            List<Map<String, Object>> cityRows = jdbc.queryForList(
                "SELECT city_id, city FROM city WHERE city_id IN (" + ph + ")",
                cityIds.toArray());
            for (Map<String, Object> cr : cityRows) cityMap.put(cr.get("city_id"), String.valueOf(cr.get("city")));
        } catch (Exception ignore) {}
        for (Map<String, Object> r : rows) {
            r.put("city", cityMap.getOrDefault(r.get("city_id"), ""));
        }
    }

    private java.time.LocalDateTime toLocalDateTime(Object val) {
        if (val instanceof java.time.LocalDateTime) return (java.time.LocalDateTime) val;
        if (val instanceof java.sql.Timestamp) return ((java.sql.Timestamp) val).toLocalDateTime();
        if (val instanceof java.time.LocalDate) return ((java.time.LocalDate) val).atStartOfDay();
        if (val instanceof java.util.Date) return new java.sql.Timestamp(((java.util.Date) val).getTime()).toLocalDateTime();
        if (val instanceof String s) {
            try { return java.time.LocalDateTime.parse(s.replace(" ", "T").substring(0, 19)); } catch (Exception ignore) {}
            try { return java.time.LocalDate.parse(s.substring(0, 10)).atStartOfDay(); } catch (Exception ignore) {}
        }
        return null;
    }

    private List<ColumnInfo> filterBusinessColumns(String table, List<ColumnInfo> cols, List<Map<String, Object>> rows) {
        Set<String> allowed = BUSINESS_VIEW_FIELDS.get(table);
        boolean admin = isAdminRole();
        List<ColumnInfo> base = new ArrayList<>();
        for (ColumnInfo c : cols) {
            if (admin || allowed == null || allowed.contains(c.getName())) {
                base.add(c);
            }
        }
        Set<String> existingNames = base.stream().map(ColumnInfo::getName).collect(java.util.stream.Collectors.toSet());
        Set<String> rowKeys = new LinkedHashSet<>();
        if (rows != null) {
            for (Map<String, Object> r : rows) rowKeys.addAll(r.keySet());
        }
        for (Map.Entry<String, String> e : ENRICH_COLUMN_LABELS.entrySet()) {
            String name = e.getKey();
            if (existingNames.contains(name)) continue;
            if (!rowKeys.contains(name)) continue;
            if (!admin && (allowed == null || !allowed.contains(name))) continue;
            ColumnInfo ci = new ColumnInfo();
            ci.setName(name);
            ci.setLabel(e.getValue());
            ci.setTypeName("VARCHAR");
            ci.setSize(255);
            ci.setNullable(true);
            ci.setPrimaryKey(false);
            ci.setSensitive(false);
            ci.setEditable(false);
            ci.setDisplayHint(null);
            base.add(ci);
        }
        return base;
    }

    private List<Map<String, Object>> filterBusinessRows(String table, List<Map<String, Object>> rows) {
        if (isAdminRole()) return rows;
        Set<String> allowed = BUSINESS_VIEW_FIELDS.get(table);
        if (allowed == null) return rows;
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> filtered = new LinkedHashMap<>();
            for (String col : allowed) {
                if (row.containsKey(col)) filtered.put(col, row.get(col));
            }
            out.add(filtered);
        }
        return out;
    }

    private List<String> filterKeywordColsForRole(String table, List<ColumnInfo> allCols) {
        if (isAdminRole()) return allCols.stream().filter(c -> isStringType(c.getTypeName())).map(ColumnInfo::getName).toList();
        Set<String> allowed = BUSINESS_VIEW_FIELDS.getOrDefault(table, Set.of());
        List<String> out = new ArrayList<>();
        for (ColumnInfo c : allCols) {
            if (allowed.contains(c.getName()) && isStringType(c.getTypeName())) out.add(c.getName());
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

    /**
     * 写入权限（业务化 W1）：admin 全表可写；employee 仅 payment/rental（开单业务），
     * 且 user_id/dept_id 由服务端强制注入（前端传值无效）。
     */
    private void requireWrite(String table) {
        if (isAdminRole()) return;
        if (isEmployeeRole() && ("payment".equals(table) || "rental".equals(table))) return;
        throw new SecurityException("无该表的写入权限（仅管理员；店员仅可开租赁/支付单）");
    }

    private boolean isEmployeeRole() {
        try {
            return StpUtil.getRoleList().contains("employee");
        } catch (Exception e) {
            return false;
        }
    }

    /** employee 写入时强制注入本人 user_id 与主部门 dept_id */
    private void injectEmployeeScope(String table, Map<String, Object> data) {
        if (isAdminRole() || !isEmployeeRole()) return;
        if (!("payment".equals(table) || "rental".equals(table))) return;
        Long uid = StpUtil.getLoginIdAsLong();
        data.put("user_id", uid);
        List<Long> depts = jdbc.queryForList(
                "SELECT dept_id FROM sys_user_dept WHERE user_id = ? ORDER BY dept_id LIMIT 1", Long.class, uid);
        if (depts.isEmpty()) throw new SecurityException("当前用户未挂载部门");
        data.put("dept_id", depts.get(0));
    }

    /**
     * 编辑表单 dept_id/user_id 下拉选项（仅 admin）：真实部门与用户，保证写入值合法。
     */
    public Map<String, Object> getScopeRefs() {
        requireAdmin();
        Map<String, Object> r = new LinkedHashMap<>();
        try {
            r.put("depts", jdbc.queryForList("SELECT id, name, parent_id FROM sys_dept WHERE status='ACTIVE' ORDER BY parent_id, id"));
        } catch (Exception e) {
            r.put("depts", List.of());
        }
        try {
            r.put("users", jdbc.queryForList("SELECT id, username, nickname FROM sys_user ORDER BY id"));
        } catch (Exception e) {
            r.put("users", List.of());
        }
        return r;
    }

    private static final Set<String> NON_EDITABLE_COLUMNS = Set.of("last_update", "create_date", "last_updated", "created_at", "updated_at");

    private String computeDisplayHint(String typeName, String colName) {
        if (colName == null) return null;
        String tn = typeName != null ? typeName.toUpperCase() : "";
        String cn = colName.toLowerCase();
        if (cn.contains("amount") || cn.contains("price") || cn.contains("cost") || cn.contains("rate")) return "currency";
        if (cn.equals("active") || tn.contains("BOOL") || tn.contains("BIT")) return "badge";
        if (tn.contains("DATETIME") || tn.contains("TIMESTAMP")) return "datetime";
        if (tn.contains("DATE")) return "date";
        if (tn.contains("INT") || tn.contains("BIGINT") || tn.contains("SMALLINT") || tn.contains("TINYINT")) return "number";
        if (tn.contains("DECIMAL") || tn.contains("FLOAT") || tn.contains("DOUBLE") || tn.contains("NUMERIC")) return "decimal";
        return null;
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
            if (NON_EDITABLE_COLUMNS.contains(e.getKey())) continue;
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

    /**
     * payment/rental 的 user_id/dept_id 必须真实存在（sys_user/sys_dept），
     * 防止写入悬空孤儿数据（此前 dept_id DEFAULT 1 即可产生）。
     *
     * @param require true=新增：两列必填（列 NOT NULL 且已去除默认值）；false=更新：有则校验
     */
    private void validateScopeColumns(String table, Map<String, Object> data, boolean require) {
        if (!("payment".equals(table) || "rental".equals(table))) return;
        for (String col : List.of("user_id", "dept_id")) {
            Object v = data.get(col);
            if (v == null) {
                if (require) {
                    throw new IllegalArgumentException("缺少必填字段 " + col + "（" +
                            ("user_id".equals(col) ? "操作人" : "所属部门") + "）");
                }
                continue;
            }
            String refTable = "user_id".equals(col) ? "sys_user" : "sys_dept";
            Long id = ((Number) v).longValue();
            Integer exists = jdbc.queryForObject("SELECT COUNT(*) FROM " + refTable + " WHERE id = ?", Integer.class, id);
            if (exists == null || exists == 0) {
                throw new IllegalArgumentException(
                        ("user_id".equals(col) ? "操作人" : "部门") + "不存在: " + id);
            }
        }
    }

    /**
     * 校验并返回原因：合法返回 null，非法返回中文原因。
     */
    private String scopeErrorReason(String table, Map<String, Object> data, Set<Long> validDepts, Set<Long> validUsers) {
        if (!("payment".equals(table) || "rental".equals(table))) return null;
        for (String col : List.of("user_id", "dept_id")) {
            Object v = data.get(col);
            if (v == null) {
                return "缺少必填字段 " + col + "（" + ("user_id".equals(col) ? "操作人" : "所属部门") + "）";
            }
            Long id = ((Number) v).longValue();
            Set<Long> valid = "user_id".equals(col) ? validUsers : validDepts;
            if (!valid.contains(id)) {
                return ("user_id".equals(col) ? "操作人" : "部门") + "不存在: " + id;
            }
        }
        return null;
    }

    public Map<String, Object> insertRow(String table, Map<String, Object> data) {
        validateTable(table);
        requireWrite(table);
        injectEmployeeScope(table, data);
        List<String> cols = whitelistColumns(table, data, true);
        if (cols.isEmpty()) throw new IllegalArgumentException("no valid columns to insert");
        validateScopeColumns(table, data, true);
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
        if (!isAdminRole() && isEmployeeRole()) {
            // W1 店员归还登记：仅 rental 表、仅 return_date、仅自己经手的行、归还时间强制 NOW()
            if (!"rental".equals(table)) throw new SecurityException("店员仅可做租赁归还登记");
            List<String> cols = whitelistColumns(table, data, true);
            if (cols.size() != 1 || !cols.contains("return_date")) {
                throw new SecurityException("店员仅可修改归还时间（归还登记）");
            }
            Long uid = StpUtil.getLoginIdAsLong();
            int n = jdbc.update("UPDATE rental SET return_date = NOW() WHERE rental_id = ? AND user_id = ? AND return_date IS NULL",
                    pkValue, uid);
            if (n == 0) throw new IllegalArgumentException("归还登记失败（租赁单不存在、非本人经手或已归还）");
            return jdbc.queryForMap("SELECT * FROM rental WHERE rental_id = ?", pkValue);
        }
        requireAdmin();
        ColumnInfo pk = pkColumn(table);
        if (pk == null) throw new IllegalArgumentException("table has no primary key");
        List<String> cols = whitelistColumns(table, data, true);
        if (cols.isEmpty()) throw new IllegalArgumentException("no valid columns to update");
        validateScopeColumns(table, data, false);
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
        try {
            int n = jdbc.update("DELETE FROM " + table + " WHERE " + pk.getName() + " = ?", pkValue);
            if (n == 0) throw new IllegalArgumentException("row not found: " + pk.getName() + "=" + pkValue);
        } catch (DataIntegrityViolationException e) {
            // 外键被引用：不再透传数据库原生错误
            throw new IllegalArgumentException("该记录存在关联数据（租赁/支付/库存等引用），请先处理关联记录后再删除");
        }
    }

    public Map<String, Object> importCsv(String table, byte[] csvBytes) {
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

        Set<Long> validDepts = new HashSet<>();
        Set<Long> validUsers = new HashSet<>();
        if ("payment".equals(table) || "rental".equals(table)) {
            jdbc.query("SELECT id FROM sys_dept", rs -> { validDepts.add(rs.getLong(1)); });
            jdbc.query("SELECT id FROM sys_user", rs -> { validUsers.add(rs.getLong(1)); });
        }

        int imported = 0;
        int failed = 0;
        List<String> errors = new ArrayList<>();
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
                    insertData.put(col, convertValue(table, col, String.valueOf(data.get(col))));
                }
                String reason = scopeErrorReason(table, insertData, validDepts, validUsers);
                if (reason != null) throw new IllegalArgumentException(reason);
                insertRowInternal(table, insertData);
                imported++;
            } catch (Exception e) {
                failed++;
                if (errors.size() < 50) errors.add("\u7B2C " + (i + 1) + " \u884C: " + e.getMessage());
                log.warn("import row {} fail: {}", i + 1, e.getMessage());
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("imported", imported);
        result.put("failed", failed);
        result.put("errors", errors);
        return result;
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
        String tn = (ci.getTypeName() != null ? ci.getTypeName() : "").toUpperCase();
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
        private String label;
        private String typeName;
        private int size;
        private boolean nullable;
        private boolean primaryKey;
        private boolean sensitive;
        private boolean editable;
        private String displayHint;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class DataTablePerm {
        private boolean canQuery;
        private boolean canExport;
    }


    private List<Map<String, Object>> formatRows(List<Map<String, Object>> rows) {
        if (rows == null || rows.isEmpty()) return rows;
        java.time.format.DateTimeFormatter fmt = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> r = new LinkedHashMap<>();
            for (Map.Entry<String, Object> e : row.entrySet()) {
                Object val = e.getValue();
                if (val instanceof java.time.LocalDateTime) {
                    val = ((java.time.LocalDateTime) val).format(fmt);
                } else if (val instanceof java.time.LocalDate) {
                    val = val.toString();
                } else if (val instanceof java.sql.Timestamp) {
                    val = ((java.sql.Timestamp) val).toLocalDateTime().format(fmt);
                } else if (val instanceof java.sql.Date) {
                    val = val.toString();
                } else if (val instanceof Boolean) {
                    val = (Boolean) val ? "true" : "false";
                }
                r.put(e.getKey(), val);
            }
            out.add(r);
        }
        return out;
    }

    public Map<String, Object> getOverview() {
        Map<String, Object> r = new LinkedHashMap<>();
        try { r.put("customers", jdbc.queryForObject(rewriteWithScope("SELECT COUNT(*) FROM customer"), Long.class)); }
        catch (Exception e) { r.put("customers", 0L); }
        try { r.put("films", jdbc.queryForObject(rewriteWithScope("SELECT COUNT(*) FROM film"), Long.class)); }
        catch (Exception e) { r.put("films", 0L); }
        try { r.put("inventory", jdbc.queryForObject(rewriteWithScope("SELECT COUNT(*) FROM inventory"), Long.class)); }
        catch (Exception e) { r.put("inventory", 0L); }
        try { r.put("totalRevenue", jdbc.queryForObject(rewriteWithScope("SELECT COALESCE(SUM(amount),0) FROM payment"), java.math.BigDecimal.class)); }
        catch (Exception e) { r.put("totalRevenue", java.math.BigDecimal.ZERO); }
        try { r.put("rentals", jdbc.queryForObject(rewriteWithScope("SELECT COUNT(*) FROM rental"), Long.class)); }
        catch (Exception e) { r.put("rentals", 0L); }
        try { r.put("activeRentals", jdbc.queryForObject(rewriteWithScope("SELECT COUNT(*) FROM rental WHERE return_date IS NULL"), Long.class)); }
        catch (Exception e) { r.put("activeRentals", 0L); }

        try {
            // 数据期最后 12 个月（升序展示），口径随真实数据期而非"近30天"
            String sql = "SELECT * FROM (SELECT DATE_FORMAT(payment_date, '%Y-%m') AS m, COUNT(*) AS cnt, COALESCE(SUM(amount),0) AS rev FROM payment GROUP BY m ORDER BY m DESC LIMIT 12) t ORDER BY m ASC";
            List<Map<String, Object>> trends = jdbc.queryForList(rewriteWithScope(sql));
            List<Map<String, Object>> trendList = new ArrayList<>();
            for (Map<String, Object> t : trends) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("month", t.get("m"));
                item.put("rentals", ((Number) t.get("cnt")).intValue());
                item.put("revenue", t.get("rev"));
                trendList.add(item);
            }
            r.put("trendMonthly", trendList);
        } catch (Exception e) { r.put("trendMonthly", List.of()); }

        try {
            Map<String, Object> range = jdbc.queryForMap(rewriteWithScope("SELECT MIN(payment_date) AS min_d, MAX(payment_date) AS max_d FROM payment"));
            java.time.format.DateTimeFormatter mf = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM");
            java.time.LocalDateTime minD = toLocalDateTime(range.get("min_d"));
            java.time.LocalDateTime maxD = toLocalDateTime(range.get("max_d"));
            r.put("periodStart", minD != null ? minD.format(mf) : "");
            r.put("periodEnd", maxD != null ? maxD.format(mf) : "");
        } catch (Exception e) {
            r.put("periodStart", "");
            r.put("periodEnd", "");
        }
        r.put("snapshotDate", snapshotDate);

        try {
            String rdSql = "SELECT rating, COUNT(*) AS cnt FROM film GROUP BY rating ORDER BY FIELD(rating,'G','PG','PG-13','R','NC-17')";
            List<Map<String, Object>> rd = jdbc.queryForList(rewriteWithScope(rdSql));
            List<Map<String, Object>> rdList = new ArrayList<>();
            for (Map<String, Object> row : rd) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("rating", row.get("rating"));
                item.put("cnt", ((Number) row.get("cnt")).intValue());
                rdList.add(item);
            }
            r.put("ratingDistribution", rdList);
        } catch (Exception e) { r.put("ratingDistribution", List.of()); }

        try {
            String topFilmsSql = "SELECT f.title, COUNT(r.rental_id) AS rentals FROM film f JOIN inventory i ON f.film_id=i.film_id JOIN rental r ON i.inventory_id=r.inventory_id GROUP BY f.film_id ORDER BY rentals DESC LIMIT 10";
            List<Map<String, Object>> topFilms = jdbc.queryForList(rewriteWithScope(topFilmsSql));
            List<Map<String, Object>> filmList = new ArrayList<>();
            for (Map<String, Object> tf : topFilms) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("title", tf.get("title"));
                item.put("rentals", ((Number) tf.get("rentals")).intValue());
                filmList.add(item);
            }
            r.put("topFilms", filmList);
        } catch (Exception e) { r.put("topFilms", List.of()); }

        try {
            String topCustsSql = "SELECT c.first_name, c.last_name, SUM(p.amount) AS total_spent, COUNT(r.rental_id) AS rentals " +
                    "FROM customer c JOIN rental r ON c.customer_id=r.customer_id " +
                    "JOIN payment p ON p.rental_id=r.rental_id " +
                    "GROUP BY c.customer_id ORDER BY total_spent DESC LIMIT 5";
            List<Map<String, Object>> topCusts = jdbc.queryForList(rewriteWithScope(topCustsSql));
            List<Map<String, Object>> custList = new ArrayList<>();
            for (Map<String, Object> tc : topCusts) {
                Map<String, Object> item = new LinkedHashMap<>();
                String fn = String.valueOf(tc.get("first_name"));
                String ln = String.valueOf(tc.get("last_name"));
                item.put("name", fn + " " + ln);
                item.put("total_spent", tc.get("total_spent"));
                item.put("rentals", ((Number) tc.get("rentals")).intValue());
                custList.add(item);
            }
            r.put("topCustomers", custList);
        } catch (Exception e) { r.put("topCustomers", List.of()); }

        try {
            Map<String, Object> activeStats = new LinkedHashMap<>();
            String activeSql = "SELECT active, COUNT(*) AS cnt FROM customer GROUP BY active";
            List<Map<String, Object>> activeRows = jdbc.queryForList(rewriteWithScope(activeSql));
            long active = 0, inactive = 0;
            for (Map<String, Object> ar : activeRows) {
                Object a = ar.get("active");
                long cnt = ((Number) ar.get("cnt")).longValue();
                if (a instanceof Boolean) {
                    if ((Boolean) a) active = cnt; else inactive = cnt;
                } else if (a instanceof Number) {
                    if (((Number) a).intValue() == 1) active = cnt; else inactive = cnt;
                } else if (a != null && a.toString().equalsIgnoreCase("true")) {
                    active = cnt;
                } else {
                    inactive = cnt;
                }
            }
            long total = active + inactive;
            int ratio = total > 0 ? (int) Math.round(active * 100.0 / total) : 0;
            activeStats.put("active", active);
            activeStats.put("inactive", inactive);
            activeStats.put("ratio", ratio);
            r.put("activeStats", activeStats);
        } catch (Exception e) { r.put("activeStats", Map.of("active", 0, "inactive", 0, "ratio", 0)); }

        return r;
    }

    public byte[] exportExcel(String table, Integer limit) {
        List<Map<String, Object>> rows = export(table, limit);
        List<ColumnInfo> cols = schemaCache.get(table);
        try (SXSSFWorkbook wb = new SXSSFWorkbook(1000);
             java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet(table);

            Row headerRow = sheet.createRow(0);
            CellStyle headerStyle = wb.createCellStyle();
            Font headerFont = wb.createFont();
            headerFont.setBold(true);
            headerStyle.setFont(headerFont);
            headerStyle.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
            headerStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            headerStyle.setBorderBottom(BorderStyle.THIN);
            headerStyle.setBorderTop(BorderStyle.THIN);
            headerStyle.setBorderLeft(BorderStyle.THIN);
            headerStyle.setBorderRight(BorderStyle.THIN);
            for (int i = 0; i < cols.size(); i++) {
                Cell cell = headerRow.createCell(i);
                String label = cols.get(i).getLabel() != null ? cols.get(i).getLabel() : cols.get(i).getName();
                cell.setCellValue(label);
                cell.setCellStyle(headerStyle);
            }

            int rowNum = 1;
            for (Map<String, Object> row : rows) {
                Row excelRow = sheet.createRow(rowNum++);
                for (int i = 0; i < cols.size(); i++) {
                    Object val = row.get(cols.get(i).getName());
                    Cell cell = excelRow.createCell(i);
                    setCellValue(cell, val);
                }
            }

            for (int i = 0; i < cols.size(); i++) {
                ((org.apache.poi.xssf.streaming.SXSSFSheet) sheet).trackAllColumnsForAutoSizing();
                sheet.autoSizeColumn(i);
            }
            wb.write(bos);
            return bos.toByteArray();
        } catch (Exception e) {
            throw new RuntimeException("Excel export failed: " + e.getMessage(), e);
        }
    }

    private void setCellValue(Cell cell, Object val) {
        if (val == null) {
            cell.setBlank();
        } else if (val instanceof Number n) {
            cell.setCellValue(n.doubleValue());
        } else if (val instanceof Boolean b) {
            cell.setCellValue(b);
        } else if (val instanceof java.util.Date d) {
            cell.setCellValue(d);
        } else {
            cell.setCellValue(String.valueOf(val));
        }
    }

    public Map<String, Object> importExcel(String table, java.io.InputStream is) {
        List<ColumnInfo> cols = schemaCache.get(table);
        List<String> insertCols = new ArrayList<>();
        for (ColumnInfo c : cols) {
            if (c.isPrimaryKey()) continue;
            if (c.getName().equalsIgnoreCase("last_update")) continue;
            if (c.getName().equalsIgnoreCase("create_date")) continue;
            insertCols.add(c.getName());
        }

        Map<String, Integer> colIndex = new LinkedHashMap<>();
        List<Object[]> dataRows = new ArrayList<>();
        int success = 0;
        int fail = 0;
        List<String> errors = new ArrayList<>();

        try (Workbook wb = new XSSFWorkbook(is)) {
            Sheet sheet = wb.getSheetAt(0);
            if (sheet == null || sheet.getLastRowNum() < 1) {
                throw new IllegalArgumentException("Excel 为空");
            }

            Row headerRow = sheet.getRow(0);
            for (int cIdx = 0; cIdx < headerRow.getLastCellNum(); cIdx++) {
                Cell cell = headerRow.getCell(cIdx);
                String h = cell != null ? cell.getStringCellValue().trim() : "";
                if (h.isBlank()) continue;
                for (ColumnInfo c : cols) {
                    if (h.equalsIgnoreCase(c.getName()) || h.equals(c.getLabel())) {
                        colIndex.put(c.getName(), cIdx);
                        break;
                    }
                }
            }

            Set<Long> validDepts = new HashSet<>();
            Set<Long> validUsers = new HashSet<>();
            if ("payment".equals(table) || "rental".equals(table)) {
                jdbc.query("SELECT id FROM sys_dept", rs -> { validDepts.add(rs.getLong(1)); });
                jdbc.query("SELECT id FROM sys_user", rs -> { validUsers.add(rs.getLong(1)); });
            }

            for (int r = 1; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if (row == null) continue;
                boolean hasData = false;
                Object[] values = new Object[insertCols.size()];
                for (int i = 0; i < insertCols.size(); i++) {
                    Integer ci = colIndex.get(insertCols.get(i));
                    if (ci != null && ci < row.getLastCellNum()) {
                        Cell cell = row.getCell(ci);
                        if (cell != null) {
                            values[i] = readCellValue(cell);
                            if (values[i] != null) hasData = true;
                        }
                    }
                }
                if (!hasData) continue;
                Map<String, Object> rowData = new LinkedHashMap<>();
                for (int i = 0; i < insertCols.size(); i++) {
                    rowData.put(insertCols.get(i), values[i]);
                }
                String reason = scopeErrorReason(table, rowData, validDepts, validUsers);
                if (reason != null) {
                    fail++;
                    if (errors.size() < 50) errors.add("第 " + (r + 1) + " 行: " + reason);
                    continue;
                }
                dataRows.add(values);
            }
            java.sql.Connection conn = null;
            java.sql.PreparedStatement ps = null;
            try {
                conn = dataSource.getConnection();
                conn.setAutoCommit(false);
                String placeholders = String.join(", ", java.util.Collections.nCopies(insertCols.size(), "?"));
                String sql = "INSERT INTO " + table + " (" + String.join(", ", insertCols) + ") VALUES (" + placeholders + ")";
                ps = conn.prepareStatement(sql);
                for (Object[] values : dataRows) {
                    for (int i = 0; i < values.length; i++) {
                        ps.setObject(i + 1, values[i]);
                    }
                    ps.addBatch();
                }
                int[] results = ps.executeBatch();
                conn.commit();
                for (int r : results) {
                    if (r > 0) success += r;
                }
                fail += dataRows.size() - success;
            } catch (Exception e) {
                if (conn != null) { try { conn.rollback(); } catch (Exception ignore) {} }
                errors.add(e.getMessage());
                success = 0;
                fail = dataRows.size() + fail;
            } finally {
                if (ps != null) try { ps.close(); } catch (Exception ignore) {}
                if (conn != null) try { conn.close(); } catch (Exception ignore) {}
            }
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("Excel 读取失败: " + e.getMessage(), e);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("success", success);
        result.put("fail", fail);
        result.put("errors", errors);
        return result;
    }

    private Object readCellValue(Cell cell) {
        return switch (cell.getCellType()) {
            case STRING -> cell.getStringCellValue().trim();
            case NUMERIC -> {
                if (DateUtil.isCellDateFormatted(cell)) yield cell.getLocalDateTimeCellValue();
                double v = cell.getNumericCellValue();
                if (v == Math.floor(v) && !Double.isInfinite(v)) yield (long) v;
                yield v;
            }
            case BOOLEAN -> cell.getBooleanCellValue();
            case FORMULA -> {
                try { yield cell.getStringCellValue(); }
                catch (Exception e) { yield cell.getNumericCellValue(); }
            }
            case BLANK -> null;
            default -> null;
        };
    }

}