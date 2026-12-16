package com.checkdata.agent.sys.service;

import cn.dev33.satoken.stp.StpUtil;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 角色业务视图服务（业务化优化：员工工作台 / 经理经营台 / 分析师分析台 / 市场选品台）。
 * <p>
 * 所有查询按当前登录用户构造（user_id=本人 / dept 范围），与行级权限一致；
 * 员工开单类写入走强制注入（user_id=本人、dept_id=本部门），前端传值无效。
 */
@Slf4j
@Service
public class BizViewService {

    private final JdbcTemplate jdbc;
    private final DataSource dataSource;
    private final DeptTreeCache deptTreeCache;

    public BizViewService(@Qualifier("jdbcTemplate") JdbcTemplate jdbc, DataSource dataSource,
                          DeptTreeCache deptTreeCache) {
        this.jdbc = jdbc;
        this.dataSource = dataSource;
        this.deptTreeCache = deptTreeCache;
    }

    // ==================== 基础工具 ====================

    private Long currentUserId() {
        if (!StpUtil.isLogin()) throw new SecurityException("未登录");
        return StpUtil.getLoginIdAsLong();
    }

    private boolean hasRole(String role) {
        try {
            return StpUtil.getRoleList().contains(role);
        } catch (Exception e) {
            return false;
        }
    }

    private boolean isAdmin() {
        return hasRole("admin");
    }

    private boolean isEmployee() {
        return hasRole("employee");
    }

    /** 员工/管理员才能使用业务开单类接口 */
    private void requireEmployeeOrAdmin() {
        if (!isEmployee() && !isAdmin()) {
            throw new SecurityException("仅店员或管理员可执行该操作");
        }
    }

    /** 当前用户的主部门（sys_user_dept 第一条） */
    private Long currentDeptId() {
        List<Long> depts = jdbc.queryForList(
                "SELECT dept_id FROM sys_user_dept WHERE user_id = ? ORDER BY dept_id LIMIT 1",
                Long.class, currentUserId());
        if (depts.isEmpty()) throw new IllegalStateException("当前用户未挂载部门");
        return depts.get(0);
    }

    private String fullName(Map<String, Object> row, String fn, String ln) {
        Object f = row.get(fn), l = row.get(ln);
        return (f == null ? "" : f.toString()) + (l == null ? "" : " " + l.toString().trim());
    }

    private LocalDateTime toLdt(Object v) {
        if (v == null) return null;
        if (v instanceof LocalDateTime ldt) return ldt;
        if (v instanceof java.sql.Timestamp ts) return ts.toLocalDateTime();
        if (v instanceof java.time.LocalDate ld) return ld.atStartOfDay();
        if (v instanceof java.util.Date d) return new java.sql.Timestamp(d.getTime()).toLocalDateTime();
        if (v instanceof String s) {
            try {
                return LocalDateTime.parse(s.replace(" ", "T").substring(0, 19));
            } catch (Exception ignore) {
            }
        }
        return null;
    }

    private String maskEmail(Object v) {
        if (v == null) return "";
        String s = v.toString();
        int at = s.indexOf('@');
        if (at > 0) return s.charAt(0) + "***" + s.substring(at);
        return s.isEmpty() ? "" : s.charAt(0) + "***";
    }

    /** C2: 客户标签公共规则（常客/活跃/待唤醒/普通） */
    private String customerTag(long total, long recent90, LocalDateTime last) {
        if (total >= 30) return "常客";
        if (recent90 >= 3) return "活跃";
        if (last != null && last.isBefore(LocalDateTime.now().minusDays(90))) return "待唤醒";
        return "普通";
    }

    /** C1: 环比计算公共工具（本月至今 vs 上月同期，保留 1 位小数） */
    private double momPct(java.math.BigDecimal cur, java.math.BigDecimal last) {
        if (last == null || last.compareTo(java.math.BigDecimal.ZERO) == 0) return 0;
        return Math.round(cur.subtract(last).doubleValue() / last.doubleValue() * 1000) / 10.0;
    }

    private double momPct(long cur, long last) {
        if (last == 0) return 0;
        return Math.round((cur - last) * 1000.0 / last) / 10.0;
    }

    // ==================== 员工工作台 ====================

    /** W2: 工作台首页（问候 + 快捷统计 + 我的租赁/订单） */
    public Map<String, Object> employeeWorkbench() {
        requireEmployeeOrAdmin();
        Long uid = currentUserId();

        Map<String, Object> r = new LinkedHashMap<>();
        try {
            Map<String, Object> u = jdbc.queryForMap("SELECT username, nickname FROM sys_user WHERE id = ?", uid);
            r.put("username", u.get("username"));
            r.put("nickname", u.get("nickname"));
        } catch (Exception e) {
            r.put("username", "");
            r.put("nickname", "");
        }
        try {
            Map<String, Object> d = jdbc.queryForMap("SELECT id, name FROM sys_dept WHERE id = ?", currentDeptId());
            r.put("deptName", d.get("name"));
        } catch (Exception e) {
            r.put("deptName", "");
        }

        Map<String, Object> quick = new LinkedHashMap<>();
        quick.put("active", jdbc.queryForObject(
                "SELECT COUNT(*) FROM rental WHERE user_id = ? AND return_date IS NULL", Long.class, uid));
        quick.put("overdue", jdbc.queryForObject(
                "SELECT COUNT(*) FROM rental r JOIN inventory i ON r.inventory_id = i.inventory_id " +
                        "JOIN film f ON i.film_id = f.film_id " +
                        "WHERE r.user_id = ? AND r.return_date IS NULL AND NOW() > DATE_ADD(r.rental_date, INTERVAL f.rental_duration DAY)",
                Long.class, uid));
        quick.put("todayOrders", jdbc.queryForObject(
                "SELECT COUNT(*) FROM payment WHERE user_id = ? AND payment_date >= CURDATE()", Long.class, uid));
        r.put("quick", quick);

        List<Map<String, Object>> rentals = jdbc.queryForList(
                "SELECT r.rental_id, r.rental_date, r.return_date, c.customer_id, " +
                        "CONCAT(c.first_name, ' ', c.last_name) AS customer_name, f.title, f.rental_duration " +
                        "FROM rental r JOIN customer c ON r.customer_id = c.customer_id " +
                        "JOIN inventory i ON r.inventory_id = i.inventory_id JOIN film f ON i.film_id = f.film_id " +
                        "WHERE r.user_id = ? ORDER BY r.rental_id DESC LIMIT 20", uid);
        List<Map<String, Object>> rentalList = new ArrayList<>();
        for (Map<String, Object> row : rentals) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("rental_id", row.get("rental_id"));
            item.put("customer_name", row.get("customer_name"));
            item.put("film_title", row.get("title"));
            LocalDateTime rd = toLdt(row.get("return_date"));
            long overdue = 0;
            if (rd == null) {
                LocalDateTime rent = toLdt(row.get("rental_date"));
                Integer dur = row.get("rental_duration") == null ? 3 : ((Number) row.get("rental_duration")).intValue();
                if (rent != null) {
                    overdue = Math.max(0, ChronoUnit.DAYS.between(rent.plusDays(dur), LocalDateTime.now()));
                }
                item.put("status", overdue > 0 ? "超期 " + overdue + " 天" : "在租中");
                item.put("overdue_days", overdue);
            } else {
                item.put("status", "已归还");
                item.put("overdue_days", 0);
            }
            item.put("rental_date", row.get("rental_date") == null ? "" : row.get("rental_date").toString().substring(0, 16));
            rentalList.add(item);
        }
        r.put("recentRentals", rentalList);

        List<Map<String, Object>> pays = jdbc.queryForList(
                "SELECT p.payment_id, p.amount, p.payment_date, CONCAT(c.first_name, ' ', c.last_name) AS customer_name, f.title " +
                        "FROM payment p JOIN customer c ON p.customer_id = c.customer_id " +
                        "JOIN rental rr ON p.rental_id = rr.rental_id " +
                        "JOIN inventory i ON rr.inventory_id = i.inventory_id JOIN film f ON i.film_id = f.film_id " +
                        "WHERE p.user_id = ? ORDER BY p.payment_id DESC LIMIT 20", uid);
        List<Map<String, Object>> payList = new ArrayList<>();
        for (Map<String, Object> row : pays) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("payment_id", row.get("payment_id"));
            item.put("amount", row.get("amount"));
            item.put("customer_name", row.get("customer_name"));
            item.put("film_title", row.get("title"));
            item.put("payment_date", row.get("payment_date") == null ? "" : row.get("payment_date").toString().substring(0, 16));
            payList.add(item);
        }
        r.put("recentPayments", payList);
        return r;
    }

    /** W3: 待办（我的超期催还清单 + 在租清单） */
    public Map<String, Object> employeeTasks() {
        requireEmployeeOrAdmin();
        Long uid = currentUserId();

        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT r.rental_id, r.rental_date, CONCAT(c.first_name, ' ', c.last_name) AS customer_name, " +
                        "f.title, DATEDIFF(NOW(), DATE_ADD(r.rental_date, INTERVAL f.rental_duration DAY)) AS overdue_days " +
                        "FROM rental r JOIN customer c ON r.customer_id = c.customer_id " +
                        "JOIN inventory i ON r.inventory_id = i.inventory_id JOIN film f ON i.film_id = f.film_id " +
                        "WHERE r.user_id = ? AND r.return_date IS NULL " +
                        "ORDER BY overdue_days DESC", uid);

        List<Map<String, Object>> overdue = new ArrayList<>();
        List<Map<String, Object>> active = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("rental_id", row.get("rental_id"));
            item.put("customer_name", row.get("customer_name"));
            item.put("film_title", row.get("title"));
            item.put("rental_date", row.get("rental_date") == null ? "" : row.get("rental_date").toString().substring(0, 16));
            long days = ((Number) row.get("overdue_days")).longValue();
            item.put("overdue_days", days);
            if (days > 0) {
                overdue.add(item);
            } else {
                active.add(item);
            }
        }
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("overdueTotal", overdue.size());
        r.put("activeTotal", active.size());
        r.put("overdue", overdue.size() > 100 ? overdue.subList(0, 100) : overdue);
        r.put("active", active.size() > 100 ? active.subList(0, 100) : active);
        return r;
    }

    /** W4: 我的客户（服务过的客户聚合 + 标签） */
    public Map<String, Object> employeeCustomers(int page, int size) {
        requireEmployeeOrAdmin();
        Long uid = currentUserId();
        int p = Math.max(1, page);
        int s = Math.min(Math.max(1, size), 100);
        int offset = (p - 1) * s;

        long total;
        try {
            total = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM (SELECT customer_id FROM rental WHERE user_id = ? GROUP BY customer_id) t",
                    Long.class, uid);
        } catch (Exception e) {
            total = 0;
        }

        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT t.customer_id, CONCAT(c.first_name, ' ', c.last_name) AS name, c.email, " +
                        "t.total, t.last_date, t.recent90 " +
                        "FROM (SELECT customer_id, COUNT(*) AS total, MAX(rental_date) AS last_date, " +
                        "      SUM(rental_date >= DATE_SUB(NOW(), INTERVAL 90 DAY)) AS recent90 " +
                        "      FROM rental WHERE user_id = ? GROUP BY customer_id) t " +
                        "JOIN customer c ON c.customer_id = t.customer_id " +
                        "ORDER BY t.total DESC LIMIT ? OFFSET ?", uid, s, offset);

        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("customer_id", row.get("customer_id"));
            item.put("name", row.get("name"));
            item.put("email", maskEmail(row.get("email")));
            item.put("total_rentals", row.get("total"));
            item.put("last_date", row.get("last_date") == null ? "" : row.get("last_date").toString().substring(0, 10));
            long totalR = ((Number) row.get("total")).longValue();
            long recent90 = ((Number) row.get("recent90")).longValue();
            LocalDateTime last = toLdt(row.get("last_date"));
            item.put("tag", customerTag(totalR, recent90, last));
            out.add(item);
        }
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("total", total);
        r.put("page", p);
        r.put("customers", out);
        return r;
    }

    /** W5: 业绩卡（本月完成/营收/目标完成率） */
    public Map<String, Object> employeePerf() {
        requireEmployeeOrAdmin();
        Long uid = currentUserId();

        long monthRentals = jdbc.queryForObject(
                "SELECT COUNT(*) FROM rental WHERE user_id = ? AND rental_date >= DATE_FORMAT(CURDATE(), '%Y-%m-01')",
                Long.class, uid);
        java.math.BigDecimal monthRevenue = jdbc.queryForObject(
                "SELECT COALESCE(SUM(amount), 0) FROM payment WHERE user_id = ? AND payment_date >= DATE_FORMAT(CURDATE(), '%Y-%m-01')",
                java.math.BigDecimal.class, uid);

        // 上月同期（环比 + 目标基准）
        long lastPeriod = jdbc.queryForObject(
                "SELECT COUNT(*) FROM rental WHERE user_id = ? " +
                        "AND rental_date >= DATE_SUB(DATE_FORMAT(CURDATE(), '%Y-%m-01'), INTERVAL 1 MONTH) " +
                        "AND rental_date < DATE_ADD(DATE_SUB(DATE_FORMAT(CURDATE(), '%Y-%m-01'), INTERVAL 1 MONTH), INTERVAL DAY(CURDATE()) DAY)",
                Long.class, uid);

        // 目标：部门配置优先，否则上月同期 × 1.1
        Long target = null;
        try {
            target = jdbc.queryForObject(
                    "SELECT monthly_target_rentals FROM sys_dept WHERE id = ?", Long.class, currentDeptId());
        } catch (Exception ignore) {
        }
        if (target == null || target <= 0) {
            target = Math.max(1, Math.round(lastPeriod * 1.1));
        }
        int completion = (int) Math.min(999, Math.round(monthRentals * 100.0 / target));

        Map<String, Object> r = new LinkedHashMap<>();
        r.put("monthRentals", monthRentals);
        r.put("monthRevenue", monthRevenue);
        r.put("target", target);
        r.put("completion", completion);
        r.put("monthMom", momPct(monthRentals, lastPeriod));
        return r;
    }

    /** W1: 开单用影片搜索（employee 不能浏览 film 全表，此处为业务动作专用：片名 + 可租库存） */
    public List<Map<String, Object>> filmsForOrder(String keyword) {
        requireEmployeeOrAdmin();
        String like = "%" + (keyword == null ? "" : keyword.trim()) + "%";
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT f.film_id, f.title, f.rating, f.rental_rate, " +
                        "(SELECT COUNT(*) FROM inventory i WHERE i.film_id = f.film_id) AS total_stock, " +
                        "(SELECT COUNT(*) FROM inventory i JOIN rental r ON r.inventory_id = i.inventory_id " +
                        " WHERE i.film_id = f.film_id AND r.return_date IS NULL) AS rented_out " +
                        "FROM film f WHERE f.title LIKE ? ORDER BY f.film_id DESC LIMIT 20", like);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("film_id", row.get("film_id"));
            item.put("title", row.get("title"));
            item.put("rating", row.get("rating"));
            item.put("rental_rate", row.get("rental_rate"));
            long total = ((Number) row.get("total_stock")).longValue();
            long rented = ((Number) row.get("rented_out")).longValue();
            item.put("available", Math.max(0, total - rented));
            out.add(item);
        }
        return out;
    }

    /** W1: 发起租赁（开单）——事务创建 rental + payment，user_id/dept_id 强制注入本人/本部门 */
    public Map<String, Object> createRentalOrder(Long customerId, Long filmId) {
        requireEmployeeOrAdmin();
        Long uid = currentUserId();
        Long deptId = currentDeptId();
        if (customerId == null || filmId == null) {
            throw new IllegalArgumentException("客户与影片不能为空");
        }
        Integer custExists = jdbc.queryForObject("SELECT COUNT(*) FROM customer WHERE customer_id = ?", Integer.class, customerId);
        if (custExists == null || custExists == 0) throw new IllegalArgumentException("客户不存在: " + customerId);
        Map<String, Object> film;
        try {
            film = jdbc.queryForMap("SELECT title, rental_rate FROM film WHERE film_id = ?", filmId);
        } catch (Exception e) {
            throw new IllegalArgumentException("影片不存在: " + filmId);
        }
        Long invId = jdbc.queryForObject(
                "SELECT i.inventory_id FROM inventory i LEFT JOIN rental r ON r.inventory_id = i.inventory_id AND r.return_date IS NULL " +
                        "WHERE i.film_id = ? AND r.rental_id IS NULL ORDER BY i.inventory_id LIMIT 1",
                Long.class, filmId);
        if (invId == null) throw new IllegalArgumentException("该影片当前无可租库存");

        long rentalId;
        long paymentId;
        try (Connection conn = dataSource.getConnection()) {
            conn.setAutoCommit(false);
            try {
                // rental_date 由 rental_date 触发器置 NOW()；return_date 为 NULL（在租中）
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO rental (inventory_id, customer_id, user_id, dept_id) VALUES (?, ?, ?, ?)",
                        Statement.RETURN_GENERATED_KEYS)) {
                    ps.setLong(1, invId);
                    ps.setLong(2, customerId);
                    ps.setLong(3, uid);
                    ps.setLong(4, deptId);
                    ps.executeUpdate();
                    try (ResultSet rs = ps.getGeneratedKeys()) {
                        if (!rs.next()) throw new IllegalStateException("创建租赁单失败");
                        rentalId = rs.getLong(1);
                    }
                }
                // payment_date 由 payment_date 触发器置 NOW()
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO payment (customer_id, user_id, rental_id, amount, dept_id) VALUES (?, ?, ?, ?, ?)",
                        Statement.RETURN_GENERATED_KEYS)) {
                    ps.setLong(1, customerId);
                    ps.setLong(2, uid);
                    ps.setLong(3, rentalId);
                    ps.setBigDecimal(4, (java.math.BigDecimal) film.get("rental_rate"));
                    ps.setLong(5, deptId);
                    ps.executeUpdate();
                    try (ResultSet rs = ps.getGeneratedKeys()) {
                        if (!rs.next()) throw new IllegalStateException("创建支付单失败");
                        paymentId = rs.getLong(1);
                    }
                }
                conn.commit();
            } catch (Exception e) {
                try {
                    conn.rollback();
                } catch (Exception ignore) {
                }
                throw e;
            }
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            log.error("createRentalOrder fail", e);
            throw new RuntimeException("开单失败: " + e.getMessage(), e);
        }

        String customerName = jdbc.queryForObject(
                "SELECT CONCAT(first_name, ' ', last_name) FROM customer WHERE customer_id = ?", String.class, customerId);
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("rental_id", rentalId);
        r.put("payment_id", paymentId);
        r.put("customer_name", customerName);
        r.put("film_title", film.get("title"));
        r.put("amount", film.get("rental_rate"));
        r.put("dept_id", deptId);
        return r;
    }

    /** W1: 归还登记——仅限自己经手的在租单，归还时间强制 NOW() */
    public Map<String, Object> returnRental(Long rentalId) {
        requireEmployeeOrAdmin();
        Long uid = currentUserId();
        if (rentalId == null) throw new IllegalArgumentException("租赁单号不能为空");
        if (!isAdmin()) {
            Integer owned = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM rental WHERE rental_id = ? AND user_id = ?", Integer.class, rentalId, uid);
            if (owned == null || owned == 0) throw new SecurityException("未找到你名下的该租赁单");
            Integer returned = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM rental WHERE rental_id = ? AND return_date IS NOT NULL", Integer.class, rentalId);
            if (returned != null && returned > 0) throw new IllegalArgumentException("该租赁单已归还");
        }
        int n = jdbc.update("UPDATE rental SET return_date = NOW() WHERE rental_id = ? AND return_date IS NULL", rentalId);
        if (n == 0) throw new IllegalArgumentException("归还登记失败（租赁单不存在或已归还）");
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("rental_id", rentalId);
        r.put("returned", true);
        return r;
    }

    // ==================== 经理经营台 ====================

    private boolean isManager() {
        return hasRole("manager");
    }

    private void requireManagerOrAdmin() {
        if (!isManager() && !isAdmin()) throw new SecurityException("仅经理可访问经营台");
    }

    private String inList(List<Long> ids) {
        if (ids == null || ids.isEmpty()) return "NULL";
        return ids.stream().map(String::valueOf).collect(java.util.stream.Collectors.joining(","));
    }

    /** M1: 三层 scope 树（本人部门为根，向下展开 2 层：大区 → 分公司 → 部门） */
    public Map<String, Object> managerScopes() {
        requireManagerOrAdmin();
        Long deptId = currentDeptId();
        Map<String, Object> root = jdbc.queryForMap("SELECT id, name, parent_id FROM sys_dept WHERE id = ?", deptId);
        List<Map<String, Object>> children = jdbc.queryForList(
                "SELECT id, name, parent_id FROM sys_dept WHERE parent_id = ? AND status = 'ACTIVE' ORDER BY id", deptId);
        for (Map<String, Object> c : children) {
            List<Map<String, Object>> gc = jdbc.queryForList(
                    "SELECT id, name, parent_id FROM sys_dept WHERE parent_id = ? AND status = 'ACTIVE' ORDER BY id", c.get("id"));
            c.put("children", gc);
        }
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("root", root);
        r.put("children", children);
        return r;
    }

    /**
     * M1~M3: 指定 scope（deptId 为根）的经营总览：KPI + 环比 + 14 天趋势 + 热门影片 + 员工排行。
     * C3: period 时间口径 month=本月至今 / last=上月同期 / all=累计。
     */
    public Map<String, Object> managerOverview(Long deptId, String period) {
        requireManagerOrAdmin();
        Long scopeRoot = (deptId != null && deptId > 0) ? deptId : currentDeptId();
        List<Long> deptIds = deptTreeCache.collectWithSubtree(scopeRoot);
        String in = inList(deptIds);

        String p = period == null ? "month" : period;
        String dateCond;
        switch (p) {
            case "last" -> dateCond = "rental_date >= DATE_SUB(DATE_FORMAT(CURDATE(), '%Y-%m-01'), INTERVAL 1 MONTH) " +
                    "AND rental_date < DATE_ADD(DATE_SUB(DATE_FORMAT(CURDATE(), '%Y-%m-01'), INTERVAL 1 MONTH), INTERVAL DAY(CURDATE()) DAY)";
            case "all" -> dateCond = "1 = 1";
            default -> dateCond = "rental_date >= DATE_FORMAT(CURDATE(), '%Y-%m-01')";
        }
        String payDateCond = dateCond.replace("rental_date", "payment_date");

        Map<String, Object> r = new LinkedHashMap<>();
        try {
            Map<String, Object> d = jdbc.queryForMap("SELECT name FROM sys_dept WHERE id = ?", scopeRoot);
            r.put("scopeName", d.get("name"));
        } catch (Exception e) {
            r.put("scopeName", "");
        }
        r.put("scopeDepts", deptIds);
        r.put("period", p);

        long rentals = jdbc.queryForObject(
                "SELECT COUNT(*) FROM rental WHERE dept_id IN (" + in + ") AND " + dateCond, Long.class);
        java.math.BigDecimal revenue = jdbc.queryForObject(
                "SELECT COALESCE(SUM(amount), 0) FROM payment WHERE dept_id IN (" + in + ") AND " + payDateCond,
                java.math.BigDecimal.class);
        long activeCustomers = jdbc.queryForObject(
                "SELECT COUNT(DISTINCT customer_id) FROM rental WHERE dept_id IN (" + in + ") AND " + dateCond, Long.class);
        long staff = jdbc.queryForObject(
                "SELECT COUNT(DISTINCT user_id) FROM sys_user_dept WHERE dept_id IN (" + in + ")", Long.class);

        Map<String, Object> kpi = new LinkedHashMap<>();
        kpi.put("rentals", rentals);
        kpi.put("revenue", revenue);
        kpi.put("activeCustomers", activeCustomers);
        kpi.put("staff", staff);
        if ("month".equals(p)) {
            // 环比：本月至今 vs 上月同期
            long rentalsLast = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM rental WHERE dept_id IN (" + in + ") " +
                            "AND rental_date >= DATE_SUB(DATE_FORMAT(CURDATE(), '%Y-%m-01'), INTERVAL 1 MONTH) " +
                            "AND rental_date < DATE_ADD(DATE_SUB(DATE_FORMAT(CURDATE(), '%Y-%m-01'), INTERVAL 1 MONTH), INTERVAL DAY(CURDATE()) DAY)",
                    Long.class);
            java.math.BigDecimal revenueLast = jdbc.queryForObject(
                    "SELECT COALESCE(SUM(amount), 0) FROM payment WHERE dept_id IN (" + in + ") " +
                            "AND payment_date >= DATE_SUB(DATE_FORMAT(CURDATE(), '%Y-%m-01'), INTERVAL 1 MONTH) " +
                            "AND payment_date < DATE_ADD(DATE_SUB(DATE_FORMAT(CURDATE(), '%Y-%m-01'), INTERVAL 1 MONTH), INTERVAL DAY(CURDATE()) DAY)",
                    java.math.BigDecimal.class);
            kpi.put("rentalsMom", momPct(rentals, rentalsLast));
            kpi.put("revenueMom", momPct(revenue, revenueLast));
        } else {
            kpi.put("rentalsMom", 0);
            kpi.put("revenueMom", 0);
        }
        r.put("kpi", kpi);

        // 14 天日趋势（升序，UNION 两路聚合规避 ONLY_FULL_GROUP_BY 相关子查询问题）
        List<Map<String, Object>> trend = jdbc.queryForList(
                "SELECT d, SUM(n) AS n, SUM(rev) AS rev FROM (" +
                        " SELECT DATE(rental_date) AS d, COUNT(*) AS n, 0 AS rev FROM rental WHERE dept_id IN (" + in + ") " +
                        " AND rental_date >= DATE_SUB(CURDATE(), INTERVAL 14 DAY) GROUP BY DATE(rental_date) " +
                        " UNION ALL " +
                        " SELECT DATE(payment_date) AS d, 0 AS n, SUM(amount) AS rev FROM payment WHERE dept_id IN (" + in + ") " +
                        " AND payment_date >= DATE_SUB(CURDATE(), INTERVAL 14 DAY) GROUP BY DATE(payment_date)" +
                        ") t GROUP BY d ORDER BY d");
        r.put("trend14d", trend);

        // 热门影片 TOP5（近 12 月，分类取每片首个分类避免关联放大）
        List<Map<String, Object>> hot = jdbc.queryForList(
                "SELECT f.title, " +
                        "(SELECT c.name FROM film_category fc JOIN category c ON fc.category_id = c.category_id " +
                        " WHERE fc.film_id = f.film_id ORDER BY c.category_id LIMIT 1) AS category_name, " +
                        "COUNT(r.rental_id) AS n, COALESCE(SUM(p.amount), 0) AS rev " +
                        "FROM rental r JOIN inventory i ON r.inventory_id = i.inventory_id " +
                        "JOIN film f ON i.film_id = f.film_id LEFT JOIN payment p ON p.rental_id = r.rental_id " +
                        "WHERE r.dept_id IN (" + in + ") AND r.rental_id > 16049 " +
                        "GROUP BY f.film_id, f.title ORDER BY n DESC LIMIT 5");
        r.put("hotFilms", hot);

        // 员工表现排行（当前时间口径，scope 内所有员工，含零单）
        String rentCond = dateCond.replace("rental_date", "r.rental_date");
        List<Map<String, Object>> staffRank = jdbc.queryForList(
                "SELECT u.id, u.nickname, u.username, COUNT(r.rental_id) AS n, COALESCE(SUM(p.amount), 0) AS rev " +
                        "FROM sys_user u " +
                        "JOIN (SELECT DISTINCT user_id FROM sys_user_dept WHERE dept_id IN (" + in + ")) ud ON ud.user_id = u.id " +
                        "LEFT JOIN rental r ON r.user_id = u.id AND r.dept_id IN (" + in + ") AND " + rentCond + " " +
                        "LEFT JOIN payment p ON p.rental_id = r.rental_id " +
                        "GROUP BY u.id, u.nickname, u.username ORDER BY rev DESC, n DESC");
        r.put("staffRank", staffRank);
        return r;
    }

    /** M4: 部门订单（最近 20 笔，金额对经理脱敏 ****） */
    public Map<String, Object> managerOrders(Long deptId, int limit) {
        requireManagerOrAdmin();
        Long scopeRoot = (deptId != null && deptId > 0) ? deptId : currentDeptId();
        String in = inList(deptTreeCache.collectWithSubtree(scopeRoot));
        int n = Math.min(Math.max(1, limit), 50);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT p.payment_id, p.payment_date, CONCAT(c.first_name, ' ', c.last_name) AS customer_name, f.title, u.username " +
                        "FROM payment p JOIN customer c ON p.customer_id = c.customer_id " +
                        "JOIN rental r ON p.rental_id = r.rental_id " +
                        "JOIN inventory i ON r.inventory_id = i.inventory_id JOIN film f ON i.film_id = f.film_id " +
                        "JOIN sys_user u ON p.user_id = u.id " +
                        "WHERE p.dept_id IN (" + in + ") ORDER BY p.payment_id DESC LIMIT " + n);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("payment_id", row.get("payment_id"));
            item.put("customer_name", row.get("customer_name"));
            item.put("film_title", row.get("title"));
            item.put("amount", "****");
            item.put("operator", row.get("username"));
            item.put("payment_date", row.get("payment_date") == null ? "" : row.get("payment_date").toString().substring(0, 16));
            out.add(item);
        }
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("orders", out);
        return r;
    }

    /** M4: 部门客户（scope 内客户按租赁次数排序，邮箱脱敏，金额不展示） */
    public Map<String, Object> managerCustomers(Long deptId, int page, int size) {
        requireManagerOrAdmin();
        Long scopeRoot = (deptId != null && deptId > 0) ? deptId : currentDeptId();
        String in = inList(deptTreeCache.collectWithSubtree(scopeRoot));
        int p = Math.max(1, page);
        int s = Math.min(Math.max(1, size), 100);
        int offset = (p - 1) * s;

        long total = jdbc.queryForObject(
                "SELECT COUNT(*) FROM (SELECT customer_id FROM rental WHERE dept_id IN (" + in + ") GROUP BY customer_id) t", Long.class);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT t.customer_id, CONCAT(c.first_name, ' ', c.last_name) AS name, c.email, t.total, t.last_date, t.recent90 " +
                        "FROM (SELECT customer_id, COUNT(*) AS total, MAX(rental_date) AS last_date, " +
                        "      SUM(rental_date >= DATE_SUB(NOW(), INTERVAL 90 DAY)) AS recent90 " +
                        "      FROM rental WHERE dept_id IN (" + in + ") GROUP BY customer_id) t " +
                        "JOIN customer c ON c.customer_id = t.customer_id " +
                        "ORDER BY t.total DESC LIMIT " + s + " OFFSET " + offset);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("customer_id", row.get("customer_id"));
            item.put("name", row.get("name"));
            item.put("email", maskEmail(row.get("email")));
            item.put("total_rentals", row.get("total"));
            item.put("last_date", row.get("last_date") == null ? "" : row.get("last_date").toString().substring(0, 10));
            item.put("tag", customerTag(((Number) row.get("total")).longValue(),
                    ((Number) row.get("recent90")).longValue(), toLdt(row.get("last_date"))));
            out.add(item);
        }
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("total", total);
        r.put("page", p);
        r.put("customers", out);
        return r;
    }

    // ==================== 分析师分析台 ====================

    private boolean isAnalyst() {
        return hasRole("analyst");
    }

    private void requireAnalystOrAdmin() {
        if (!isAnalyst() && !isAdmin()) throw new SecurityException("仅分析师可访问分析台");
    }

    /** 分析师数据范围（DEPT scope 的部门列表，跨区分析员为多个部门） */
    private List<Long> analystScopeDepts() {
        if (isAdmin()) return deptTreeCache.collectWithSubtree(100L);
        try {
            List<Long> depts = jdbc.queryForList(
                    "SELECT dept_id FROM sys_user_dept WHERE user_id = ? ORDER BY dept_id", Long.class, currentUserId());
            return depts;
        } catch (Exception e) {
            return List.of();
        }
    }

    /** A1: 跨部门对比矩阵（scope 内部门并排：笔数/营收/客单价，本月至今） */
    public Map<String, Object> analystCompare() {
        requireAnalystOrAdmin();
        List<Long> scope = analystScopeDepts();
        String in = inList(scope);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT d.id, d.name, " +
                        "(SELECT COUNT(*) FROM rental r WHERE r.dept_id = d.id AND r.rental_date >= DATE_FORMAT(CURDATE(), '%Y-%m-01')) AS n, " +
                        "(SELECT COALESCE(SUM(p.amount), 0) FROM payment p WHERE p.dept_id = d.id AND p.payment_date >= DATE_FORMAT(CURDATE(), '%Y-%m-01')) AS rev " +
                        "FROM sys_dept d WHERE d.id IN (" + in + ") ORDER BY rev DESC");
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("deptId", row.get("id"));
            item.put("deptName", row.get("name"));
            long n = ((Number) row.get("n")).longValue();
            java.math.BigDecimal rev = (java.math.BigDecimal) row.get("rev");
            item.put("rentals", n);
            item.put("revenue", rev);
            item.put("avgAmount", n > 0 ? Math.round(rev.doubleValue() / n * 100) / 100.0 : 0);
            out.add(item);
        }
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("scopeDepts", scope);
        r.put("departments", out);
        return r;
    }

    /** A2: 分类维度分析（营收/笔数排行 + 占比，近 12 月补种期） */
    public Map<String, Object> analystCategories() {
        requireAnalystOrAdmin();
        String in = inList(analystScopeDepts());
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT c.name, COUNT(r.rental_id) AS n, COALESCE(SUM(p.amount), 0) AS rev " +
                        "FROM rental r JOIN payment p ON p.rental_id = r.rental_id " +
                        "JOIN inventory i ON r.inventory_id = i.inventory_id " +
                        "JOIN film_category fc ON fc.film_id = i.film_id " +
                        "JOIN category c ON c.category_id = fc.category_id " +
                        "WHERE r.dept_id IN (" + in + ") AND r.rental_id > 16049 " +
                        "GROUP BY c.category_id, c.name ORDER BY rev DESC");
        double totalRev = rows.stream().mapToDouble(x -> ((java.math.BigDecimal) x.get("rev")).doubleValue()).sum();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("category", row.get("name"));
            item.put("rentals", row.get("n"));
            item.put("revenue", row.get("rev"));
            item.put("share", totalRev > 0 ? Math.round(((java.math.BigDecimal) row.get("rev")).doubleValue() / totalRev * 1000) / 10.0 : 0);
            out.add(item);
        }
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("categories", out);
        return r;
    }

    /** A3: 价格带分布（rental_rate 五档：片数/租赁数/营收，近 12 月补种期）；分析师按 scope，市场/管理员为全司口径（选品需要） */
    public Map<String, Object> analystPriceBands() {
        if (!isAnalyst() && !isMarket() && !isAdmin()) throw new SecurityException("无权访问价格带分析");
        String scopeCond = isAnalyst() ? "r.dept_id IN (" + inList(analystScopeDepts()) + ") AND " : "";
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT f.rental_rate AS band, COUNT(DISTINCT f.film_id) AS films, COUNT(r.rental_id) AS n, " +
                        "COALESCE(SUM(p.amount), 0) AS rev " +
                        "FROM rental r JOIN payment p ON p.rental_id = r.rental_id " +
                        "JOIN inventory i ON r.inventory_id = i.inventory_id " +
                        "JOIN film f ON i.film_id = f.film_id " +
                        "WHERE " + scopeCond + "r.rental_id > 16049 " +
                        "GROUP BY f.rental_rate ORDER BY f.rental_rate");
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("band", row.get("band"));
            item.put("films", row.get("films"));
            item.put("rentals", row.get("n"));
            item.put("revenue", row.get("rev"));
            out.add(item);
        }
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("bands", out);
        return r;
    }

    // ==================== 市场选品台 ====================

    private boolean isMarket() {
        return hasRole("market_staff");
    }

    private void requireMarketOrAdmin() {
        if (!isMarket() && !isAdmin()) throw new SecurityException("仅市场专员可访问选品台");
    }

    /**
     * 选品视角为公司级职能：以下聚合查询不按市场专员挂载部门过滤（仅聚合数字，不含明细行/客户信息），
     * 与行级数据权限（payment/rental 明细仍按 DEPT 过滤）不冲突。
     */

    /** K1: 热映排行 TOP20（近 12 月，租赁次数 + 营收） */
    public Map<String, Object> marketHot(int limit) {
        requireMarketOrAdmin();
        int n = Math.min(Math.max(1, limit), 50);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT f.film_id, f.title, f.release_year, COUNT(r.rental_id) AS n, COALESCE(SUM(p.amount), 0) AS rev " +
                        "FROM rental r JOIN payment p ON p.rental_id = r.rental_id " +
                        "JOIN inventory i ON r.inventory_id = i.inventory_id " +
                        "JOIN film f ON i.film_id = f.film_id " +
                        "WHERE r.rental_id > 16049 " +
                        "GROUP BY f.film_id, f.title, f.release_year ORDER BY n DESC LIMIT " + n);
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("hotFilms", rows);
        return r;
    }

    /** K2: 库存健康度（每片库存 vs 近 30 天流转：🔥热销/⚠️滞销/💤缺货/正常） */
    public Map<String, Object> marketStock(int page, int size) {
        requireMarketOrAdmin();
        int p = Math.max(1, page);
        int s = Math.min(Math.max(1, size), 100);
        int offset = (p - 1) * s;
        long total = jdbc.queryForObject("SELECT COUNT(*) FROM film WHERE film_id > 1000", Long.class);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT f.film_id, f.title, f.rental_rate, " +
                        "(SELECT COUNT(*) FROM inventory i WHERE i.film_id = f.film_id) AS stock, " +
                        "(SELECT COUNT(*) FROM inventory i JOIN rental r ON r.inventory_id = i.inventory_id " +
                        " WHERE i.film_id = f.film_id AND r.return_date IS NULL) AS rented_out, " +
                        "(SELECT COUNT(*) FROM inventory i JOIN rental r ON r.inventory_id = i.inventory_id " +
                        " WHERE i.film_id = f.film_id AND r.rental_date >= DATE_SUB(CURDATE(), INTERVAL 30 DAY)) AS flow30d " +
                        "FROM film f WHERE f.film_id > 1000 ORDER BY f.film_id LIMIT " + s + " OFFSET " + offset);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("film_id", row.get("film_id"));
            item.put("title", row.get("title"));
            item.put("rental_rate", row.get("rental_rate"));
            long stock = ((Number) row.get("stock")).longValue();
            long rented = ((Number) row.get("rented_out")).longValue();
            long flow = ((Number) row.get("flow30d")).longValue();
            item.put("stock", stock);
            item.put("rentedOut", rented);
            item.put("flow30d", flow);
            String flag;
            if (stock == 0) flag = "缺货";
            else if (stock > 0 && flow == 0) flag = "滞销";
            else if (stock > 0 && flow >= stock * 4) flag = "热销";
            else flag = "正常";
            item.put("flag", flag);
            out.add(item);
        }
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("total", total);
        r.put("page", p);
        r.put("films", out);
        return r;
    }

    /** K3: 新片 vs 老片表现（近 12 月补种期 + 历史期对照） */
    public Map<String, Object> marketEra() {
        requireMarketOrAdmin();
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT CASE WHEN f.release_year >= 2025 THEN '新片(2025-2026)' ELSE '老片(2006及前)' END AS era, " +
                        "COUNT(r.rental_id) AS n, COALESCE(SUM(p.amount), 0) AS rev " +
                        "FROM rental r JOIN payment p ON p.rental_id = r.rental_id " +
                        "JOIN inventory i ON r.inventory_id = i.inventory_id " +
                        "JOIN film f ON i.film_id = f.film_id " +
                        "WHERE r.rental_id > 16049 GROUP BY era ORDER BY n DESC");
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("eras", rows);
        return r;
    }
}
