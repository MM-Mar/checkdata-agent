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
 * 角色业务视图服务（业务化优化：员工工作台 / 经理经营台）。
 * <p>
 * 所有查询按当前登录用户构造（user_id=本人 / dept 范围），与行级权限一致；
 * 员工开单类写入走强制注入（user_id=本人、dept_id=本部门），前端传值无效。
 * <p>
 * 角色组织瘦身（2026-12-17）：分析师分析台 / 市场选品台随角色删除，
 * 跨部门对比矩阵与分类排行并入经理经营台（见 managerOverview）。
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

    /** W2: 工作台首页（问候 + 快捷统计 + 我的租赁/订单 + 今日快报 + 本月业绩） */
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
                "SELECT COUNT(*) FROM rental WHERE user_id = ? AND return_date IS NULL AND cancelled = 0", Long.class, uid));
        quick.put("overdue", jdbc.queryForObject(
                "SELECT COUNT(*) FROM rental " +
                        "WHERE user_id = ? AND return_date IS NULL AND cancelled = 0 AND DATEDIFF(CURDATE(), DATE(rental_date)) > 7",
                Long.class, uid));
        quick.put("todayOrders", jdbc.queryForObject(
                "SELECT COUNT(*) FROM payment WHERE user_id = ? AND cancelled = 0 AND payment_date >= CURDATE()", Long.class, uid));
        r.put("quick", quick);

        // 今日快报（纯展示 4 卡：今日开单/今日收款/今日应还/超期）
        Map<String, Object> today = new LinkedHashMap<>();
        today.put("todayOrders", jdbc.queryForObject(
                "SELECT COUNT(*) FROM rental WHERE user_id = ? AND cancelled = 0 AND rental_date >= CURDATE()", Long.class, uid));
        today.put("todayRevenue", jdbc.queryForObject(
                "SELECT COALESCE(SUM(amount), 0) FROM payment WHERE user_id = ? AND cancelled = 0 AND payment_date >= CURDATE()",
                java.math.BigDecimal.class, uid));
        today.put("dueToday", jdbc.queryForObject(
                "SELECT COUNT(*) FROM rental WHERE user_id = ? AND return_date IS NULL AND cancelled = 0 " +
                        "AND DATE(rental_date) = DATE_SUB(CURDATE(), INTERVAL 7 DAY)", Long.class, uid));
        today.put("overdue", quick.get("overdue"));
        r.put("todayBrief", today);

        // 本月业绩（进度条+环比，排除作废单）
        r.put("monthPerf", employeePerfInternal(uid));

        List<Map<String, Object>> rentals = jdbc.queryForList(
                "SELECT r.rental_id, r.rental_date, r.return_date, r.cancelled, c.customer_id, " +
                        "c.name AS customer_name, f.title " +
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
            boolean cancelled = ((Number) row.get("cancelled")).intValue() == 1;
            long overdue = 0;
            if (cancelled) {
                item.put("status", "已作废");
                item.put("overdue_days", 0);
            } else if (rd == null) {
                LocalDateTime rent = toLdt(row.get("rental_date"));
                if (rent != null) {
                    // 超期统一按 7 天期限计算
                    overdue = Math.max(0, ChronoUnit.DAYS.between(rent.plusDays(7), LocalDateTime.now()));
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
                "SELECT p.payment_id, p.amount, p.payment_date, c.name AS customer_name, f.title " +
                        "FROM payment p JOIN customer c ON p.customer_id = c.customer_id " +
                        "JOIN rental rr ON p.rental_id = rr.rental_id " +
                        "JOIN inventory i ON rr.inventory_id = i.inventory_id JOIN film f ON i.film_id = f.film_id " +
                        "WHERE p.user_id = ? AND p.cancelled = 0 ORDER BY p.payment_id DESC LIMIT 20", uid);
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

    /** W3: 待办（我的超期催还清单 + 在租清单；电话完整显示，排除作废单） */
    public Map<String, Object> employeeTasks() {
        requireEmployeeOrAdmin();
        Long uid = currentUserId();

        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT r.rental_id, r.rental_date, c.name AS customer_name, c.phone AS customer_phone, " +
                        "f.title, DATEDIFF(NOW(), DATE_ADD(r.rental_date, INTERVAL 7 DAY)) AS overdue_days " +
                        "FROM rental r JOIN customer c ON r.customer_id = c.customer_id " +
                        "JOIN inventory i ON r.inventory_id = i.inventory_id JOIN film f ON i.film_id = f.film_id " +
                        "WHERE r.user_id = ? AND r.return_date IS NULL AND r.cancelled = 0 " +
                        "ORDER BY overdue_days DESC", uid);

        List<Map<String, Object>> overdue = new ArrayList<>();
        List<Map<String, Object>> active = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("rental_id", row.get("rental_id"));
            item.put("customer_name", row.get("customer_name"));
            item.put("customer_phone", row.get("customer_phone"));
            item.put("film_title", row.get("title"));
            item.put("rental_date", row.get("rental_date") == null ? "" : row.get("rental_date").toString().substring(0, 16));
            long days = ((Number) row.get("overdue_days")).longValue();
            item.put("overdue_days", days);
            item.put("due_date", row.get("rental_date") == null ? "" :
                    toLdt(row.get("rental_date")).plusDays(7).toLocalDate().toString());
            item.put("remaining_days", Math.max(0, -days));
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

    /** W4: 我的客户（服务过的客户聚合 + 标签 + 电话/城市，排除作废单） */
    public Map<String, Object> employeeCustomers(int page, int size) {
        requireEmployeeOrAdmin();
        Long uid = currentUserId();
        int p = Math.max(1, page);
        int s = Math.min(Math.max(1, size), 100);
        int offset = (p - 1) * s;

        long total;
        try {
            total = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM (SELECT customer_id FROM rental WHERE user_id = ? AND cancelled = 0 GROUP BY customer_id) t",
                    Long.class, uid);
        } catch (Exception e) {
            total = 0;
        }

        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT t.customer_id, c.name, c.phone, ci.city, " +
                        "t.total, t.last_date, t.recent90 " +
                        "FROM (SELECT customer_id, COUNT(*) AS total, MAX(rental_date) AS last_date, " +
                        "      SUM(rental_date >= DATE_SUB(NOW(), INTERVAL 90 DAY)) AS recent90 " +
                        "      FROM rental WHERE user_id = ? AND cancelled = 0 GROUP BY customer_id) t " +
                        "JOIN customer c ON c.customer_id = t.customer_id " +
                        "LEFT JOIN address a ON c.address_id = a.address_id " +
                        "LEFT JOIN city ci ON a.city_id = ci.city_id " +
                        "ORDER BY t.total DESC LIMIT ? OFFSET ?", uid, s, offset);

        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("customer_id", row.get("customer_id"));
            item.put("name", row.get("name"));
            item.put("phone", row.get("phone"));
            item.put("city", row.get("city") == null ? "" : row.get("city"));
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

    /** W5: 业绩卡（本月完成/营收/目标完成率，排除作废单） */
    public Map<String, Object> employeePerf() {
        requireEmployeeOrAdmin();
        return employeePerfInternal(currentUserId());
    }

    private Map<String, Object> employeePerfInternal(Long uid) {
        long monthRentals = jdbc.queryForObject(
                "SELECT COUNT(*) FROM rental WHERE user_id = ? AND cancelled = 0 AND rental_date >= DATE_FORMAT(CURDATE(), '%Y-%m-01')",
                Long.class, uid);
        java.math.BigDecimal monthRevenue = jdbc.queryForObject(
                "SELECT COALESCE(SUM(amount), 0) FROM payment WHERE user_id = ? AND cancelled = 0 AND payment_date >= DATE_FORMAT(CURDATE(), '%Y-%m-01')",
                java.math.BigDecimal.class, uid);

        // 上月同期（环比 + 目标基准）
        long lastPeriod = jdbc.queryForObject(
                "SELECT COUNT(*) FROM rental WHERE user_id = ? AND cancelled = 0 " +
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

    /** W1: 开单用影片搜索（employee 不能浏览 film 全表，此处为业务动作专用：片名 + 分类 + 可租库存） */
    public List<Map<String, Object>> filmsForOrder(String keyword) {
        requireEmployeeOrAdmin();
        String like = "%" + (keyword == null ? "" : keyword.trim()) + "%";
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT f.film_id, f.title, f.rating, f.rental_rate, " +
                        "(SELECT c.name FROM film_category fc JOIN category c ON fc.category_id = c.category_id " +
                        " WHERE fc.film_id = f.film_id ORDER BY c.category_id LIMIT 1) AS category_name, " +
                        "(SELECT COUNT(*) FROM inventory i WHERE i.film_id = f.film_id) AS total_stock, " +
                        "(SELECT COUNT(*) FROM inventory i JOIN rental r ON r.inventory_id = i.inventory_id " +
                        " WHERE i.film_id = f.film_id AND r.return_date IS NULL AND r.cancelled = 0) AS rented_out " +
                        "FROM film f WHERE f.title LIKE ? ORDER BY f.film_id DESC LIMIT 20", like);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("film_id", row.get("film_id"));
            item.put("title", row.get("title"));
            item.put("rating", row.get("rating"));
            item.put("rental_rate", row.get("rental_rate"));
            item.put("category", row.get("category_name"));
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
                "SELECT i.inventory_id FROM inventory i LEFT JOIN rental r ON r.inventory_id = i.inventory_id AND r.return_date IS NULL AND r.cancelled = 0 " +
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
                "SELECT name FROM customer WHERE customer_id = ?", String.class, customerId);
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
                    "SELECT COUNT(*) FROM rental WHERE rental_id = ? AND (return_date IS NOT NULL OR cancelled = 1)", Integer.class, rentalId);
            if (returned != null && returned > 0) throw new IllegalArgumentException("该租赁单已归还或已作废，不可登记归还");
        }
        int n = jdbc.update("UPDATE rental SET return_date = NOW() WHERE rental_id = ? AND return_date IS NULL AND cancelled = 0", rentalId);
        if (n == 0) throw new IllegalArgumentException("归还登记失败（租赁单不存在、已归还或已作废）");
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("rental_id", rentalId);
        r.put("returned", true);
        return r;
    }

    // ==================== 员工工作台 5 导航页（2026-12-17 重构） ====================

    /** 订单状态公共规则（在租/超期 N 天/已归还/已作废；超期按整天口径，与 tasks DATEDIFF 一致） */
    private Map<String, Object> orderStatusOf(Map<String, Object> row) {
        Map<String, Object> st = new LinkedHashMap<>();
        boolean cancelled = row.get("cancelled") != null && ((Number) row.get("cancelled")).intValue() == 1;
        LocalDateTime rd = toLdt(row.get("return_date"));
        if (cancelled) {
            st.put("status", "已作废");
            st.put("overdue_days", 0);
        } else if (rd != null) {
            st.put("status", "已归还");
            st.put("overdue_days", 0);
        } else {
            LocalDateTime rent = toLdt(row.get("rental_date"));
            long overdue = rent == null ? 0 : Math.max(0,
                    ChronoUnit.DAYS.between(rent.toLocalDate().plusDays(7), java.time.LocalDate.now()));
            st.put("status", overdue > 0 ? "超期 " + overdue + " 天" : "在租中");
            st.put("overdue_days", overdue);
        }
        return st;
    }

    /** 导航页3: 我的订单（含已作废，灰显留痕；金额完整） */
    public Map<String, Object> employeeOrders(int page, int size) {
        requireEmployeeOrAdmin();
        Long uid = currentUserId();
        int p = Math.max(1, page);
        int s = Math.min(Math.max(1, size), 100);
        int offset = (p - 1) * s;

        long total = jdbc.queryForObject(
                "SELECT COUNT(*) FROM rental WHERE user_id = ?", Long.class, uid);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT r.rental_id, r.rental_date, r.return_date, r.cancelled, c.name AS customer_name, f.title, " +
                        "p.amount " +
                        "FROM rental r JOIN customer c ON r.customer_id = c.customer_id " +
                        "JOIN inventory i ON r.inventory_id = i.inventory_id JOIN film f ON i.film_id = f.film_id " +
                        "LEFT JOIN payment p ON p.rental_id = r.rental_id " +
                        "WHERE r.user_id = ? ORDER BY r.rental_id DESC LIMIT ? OFFSET ?", uid, s, offset);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("rental_id", row.get("rental_id"));
            item.put("customer_name", row.get("customer_name"));
            item.put("film_title", row.get("title"));
            item.put("amount", row.get("amount"));
            item.put("rental_date", row.get("rental_date") == null ? "" : row.get("rental_date").toString().substring(0, 16));
            item.put("cancelled", row.get("cancelled"));
            Map<String, Object> st = orderStatusOf(row);
            item.put("status", st.get("status"));
            item.put("overdue_days", st.get("overdue_days"));
            out.add(item);
        }
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("total", total);
        r.put("page", p);
        r.put("orders", out);
        return r;
    }

    /** 导航页3: 订单详情（含该客户历史租赁，员工作废入口） */
    public Map<String, Object> employeeOrderDetail(Long rentalId) {
        requireEmployeeOrAdmin();
        Long uid = currentUserId();
        if (rentalId == null) throw new IllegalArgumentException("租赁单号不能为空");
        Map<String, Object> row;
        try {
            row = jdbc.queryForMap(
                    "SELECT r.rental_id, r.rental_date, r.return_date, r.cancelled, r.customer_id, r.user_id, " +
                            "c.name AS customer_name, c.phone AS customer_phone, f.title, f.rating, p.amount " +
                            "FROM rental r JOIN customer c ON r.customer_id = c.customer_id " +
                            "JOIN inventory i ON r.inventory_id = i.inventory_id JOIN film f ON i.film_id = f.film_id " +
                            "LEFT JOIN payment p ON p.rental_id = r.rental_id " +
                            "WHERE r.rental_id = ?", rentalId);
        } catch (Exception e) {
            throw new IllegalArgumentException("租赁单不存在: " + rentalId);
        }
        // 行级校验：员工仅能看自己经手的订单
        if (!isAdmin()) {
            Object owner = row.get("user_id");
            if (owner == null || ((Number) owner).longValue() != uid) {
                throw new SecurityException("只能查看本人经手的订单");
            }
        }
        Map<String, Object> order = new LinkedHashMap<>();
        order.put("rental_id", row.get("rental_id"));
        order.put("customer_id", row.get("customer_id"));
        order.put("customer_name", row.get("customer_name"));
        order.put("customer_phone", row.get("customer_phone"));
        order.put("film_title", row.get("title"));
        order.put("rating", row.get("rating"));
        order.put("amount", row.get("amount"));
        order.put("rental_date", row.get("rental_date") == null ? "" : row.get("rental_date").toString().substring(0, 16));
        order.put("return_date", row.get("return_date") == null ? "" : row.get("return_date").toString().substring(0, 16));
        order.put("cancelled", row.get("cancelled"));
        Map<String, Object> st = orderStatusOf(row);
        order.put("status", st.get("status"));
        order.put("overdue_days", st.get("overdue_days"));

        // 该客户历史租赁（本人经手，最近 10 单）
        List<Map<String, Object>> histRows = jdbc.queryForList(
                "SELECT r.rental_id, r.rental_date, r.return_date, r.cancelled, f.title, p.amount " +
                        "FROM rental r JOIN inventory i ON r.inventory_id = i.inventory_id JOIN film f ON i.film_id = f.film_id " +
                        "LEFT JOIN payment p ON p.rental_id = r.rental_id " +
                        "WHERE r.customer_id = ? AND r.user_id = ? ORDER BY r.rental_id DESC LIMIT 10",
                row.get("customer_id"), uid);
        List<Map<String, Object>> history = new ArrayList<>();
        for (Map<String, Object> h : histRows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("rental_id", h.get("rental_id"));
            item.put("film_title", h.get("title"));
            item.put("amount", h.get("amount"));
            item.put("rental_date", h.get("rental_date") == null ? "" : h.get("rental_date").toString().substring(0, 16));
            item.put("status", orderStatusOf(h).get("status"));
            history.add(item);
        }

        Map<String, Object> r = new LinkedHashMap<>();
        r.put("order", order);
        r.put("history", history);
        return r;
    }

    /** 导航页4: 我的客户详情（标签/累计消费/常用分类/电话/最近租赁，本人经手口径） */
    public Map<String, Object> employeeCustomerDetail(Long customerId) {
        requireEmployeeOrAdmin();
        Long uid = currentUserId();
        if (customerId == null) throw new IllegalArgumentException("客户编号不能为空");

        // admin 可看任意客户；员工限自己服务过的客户 + 公司级零租赁新客（刚登记尚未产生归属）
        if (!isAdmin()) {
            Integer served = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM rental WHERE customer_id = ? AND user_id = ? AND cancelled = 0",
                    Integer.class, customerId, uid);
            if (served == null || served == 0) {
                Integer any = jdbc.queryForObject(
                        "SELECT COUNT(*) FROM rental WHERE customer_id = ? AND cancelled = 0",
                        Integer.class, customerId);
                if (any == null || any > 0) {
                    throw new SecurityException("只能查看自己服务过的客户");
                }
            }
        }
        Map<String, Object> c;
        try {
            c = jdbc.queryForMap(
                    "SELECT c.customer_id, c.name, c.phone, ci.city FROM customer c " +
                            "LEFT JOIN address a ON c.address_id = a.address_id LEFT JOIN city ci ON a.city_id = ci.city_id " +
                            "WHERE c.customer_id = ?", customerId);
        } catch (Exception e) {
            throw new IllegalArgumentException("客户不存在: " + customerId);
        }

        Map<String, Object> agg = jdbc.queryForMap(
                "SELECT COUNT(*) AS total, COALESCE(SUM(p.amount), 0) AS spent, MAX(r.rental_date) AS last_date, " +
                        "COALESCE(SUM(r.rental_date >= DATE_SUB(NOW(), INTERVAL 90 DAY)), 0) AS recent90 " +
                        "FROM rental r LEFT JOIN payment p ON p.rental_id = r.rental_id AND p.cancelled = 0 " +
                        "WHERE r.customer_id = ? AND r.cancelled = 0" + (isAdmin() ? "" : " AND r.user_id = " + uid),
                customerId);

        // 常用分类（本人经手，按租赁次数）
        String catCond = isAdmin() ? "" : " AND r.user_id = " + uid;
        List<Map<String, Object>> cats = jdbc.queryForList(
                "SELECT c2.name, COUNT(r.rental_id) AS n FROM rental r " +
                        "JOIN inventory i ON r.inventory_id = i.inventory_id " +
                        "JOIN film_category fc ON fc.film_id = i.film_id JOIN category c2 ON c2.category_id = fc.category_id " +
                        "WHERE r.customer_id = ? AND r.cancelled = 0" + catCond +
                        " GROUP BY c2.category_id, c2.name ORDER BY n DESC LIMIT 3", customerId);
        List<String> favCats = new ArrayList<>();
        for (Map<String, Object> cr : cats) favCats.add(String.valueOf(cr.get("name")));

        // 最近租赁（最近 5 单）
        List<Map<String, Object>> recRows = jdbc.queryForList(
                "SELECT r.rental_id, r.rental_date, r.return_date, r.cancelled, f.title " +
                        "FROM rental r JOIN inventory i ON r.inventory_id = i.inventory_id JOIN film f ON i.film_id = f.film_id " +
                        "WHERE r.customer_id = ? AND r.cancelled = 0" + catCond +
                        " ORDER BY r.rental_date DESC LIMIT 5", customerId);
        List<Map<String, Object>> recent = new ArrayList<>();
        for (Map<String, Object> rr : recRows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("rental_id", rr.get("rental_id"));
            item.put("film_title", rr.get("title"));
            item.put("rental_date", rr.get("rental_date") == null ? "" : rr.get("rental_date").toString().substring(0, 10));
            item.put("status", orderStatusOf(rr).get("status"));
            recent.add(item);
        }

        long total = ((Number) agg.get("total")).longValue();
        long recent90 = ((Number) agg.get("recent90")).longValue();
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("customer_id", c.get("customer_id"));
        info.put("name", c.get("name"));
        info.put("phone", c.get("phone"));
        info.put("city", c.get("city") == null ? "" : c.get("city"));
        info.put("tag", customerTag(total, recent90, toLdt(agg.get("last_date"))));
        info.put("total_rentals", total);
        info.put("total_spent", agg.get("spent"));
        info.put("fav_categories", favCats);
        info.put("last_date", agg.get("last_date") == null ? "" : agg.get("last_date").toString().substring(0, 10));

        Map<String, Object> r = new LinkedHashMap<>();
        r.put("customer", info);
        r.put("recent", recent);
        return r;
    }

    /** 导航页5: 影片目录（片名/分类/评级/费率/在架库存/热度，分页） */
    public Map<String, Object> filmsCatalog(String keyword, int page, int size) {
        requireEmployeeOrAdmin();
        String like = "%" + (keyword == null ? "" : keyword.trim()) + "%";
        int p = Math.max(1, page);
        int s = Math.min(Math.max(1, size), 100);
        int offset = (p - 1) * s;

        long total = jdbc.queryForObject(
                "SELECT COUNT(*) FROM film f WHERE f.title LIKE ?", Long.class, like);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT f.film_id, f.title, f.release_year, f.rating, f.rental_rate, " +
                        "(SELECT c.name FROM film_category fc JOIN category c ON fc.category_id = c.category_id " +
                        " WHERE fc.film_id = f.film_id ORDER BY c.category_id LIMIT 1) AS category_name, " +
                        "(SELECT COUNT(*) FROM inventory i WHERE i.film_id = f.film_id) AS total_stock, " +
                        "(SELECT COUNT(*) FROM inventory i JOIN rental r ON r.inventory_id = i.inventory_id " +
                        " WHERE i.film_id = f.film_id AND r.return_date IS NULL AND r.cancelled = 0) AS rented_out, " +
                        "(SELECT COUNT(*) FROM inventory i JOIN rental r ON r.inventory_id = i.inventory_id " +
                        " WHERE i.film_id = f.film_id AND r.cancelled = 0 AND r.rental_date >= DATE_SUB(CURDATE(), INTERVAL 30 DAY)) AS flow30d " +
                        "FROM film f WHERE f.title LIKE ? " +
                        "ORDER BY f.film_id DESC LIMIT ? OFFSET ?", like, s, offset);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("film_id", row.get("film_id"));
            item.put("title", row.get("title"));
            item.put("release_year", row.get("release_year"));
            item.put("category", row.get("category_name"));
            item.put("rating", row.get("rating"));
            item.put("rental_rate", row.get("rental_rate"));
            long stock = ((Number) row.get("total_stock")).longValue();
            long rented = ((Number) row.get("rented_out")).longValue();
            long flow = ((Number) row.get("flow30d")).longValue();
            item.put("stock", stock);
            item.put("available", Math.max(0, stock - rented));
            item.put("flow30d", flow);
            item.put("hot", flow >= stock * 4 && stock > 0);
            out.add(item);
        }
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("total", total);
        r.put("page", p);
        r.put("films", out);
        return r;
    }

    /** 导航页5: 影片卡片（简介/分类/演员/评级/库存/热度） */
    public Map<String, Object> filmCard(Long filmId) {
        requireEmployeeOrAdmin();
        return filmCardInternal(filmId);
    }

    /** T6: 影片卡片（经理入口，同一公司级卡片） */
    public Map<String, Object> managerFilmCard(Long filmId) {
        requireManagerOrAdmin();
        return filmCardInternal(filmId);
    }

    private Map<String, Object> filmCardInternal(Long filmId) {
        if (filmId == null) throw new IllegalArgumentException("影片编号不能为空");
        Map<String, Object> f;
        try {
            f = jdbc.queryForMap(
                    "SELECT f.film_id, f.title, f.description, f.release_year, f.rating, f.rental_rate, f.length " +
                            "FROM film f WHERE f.film_id = ?", filmId);
        } catch (Exception e) {
            throw new IllegalArgumentException("影片不存在: " + filmId);
        }
        List<Map<String, Object>> cats = jdbc.queryForList(
                "SELECT c.name FROM film_category fc JOIN category c ON fc.category_id = c.category_id " +
                        "WHERE fc.film_id = ? ORDER BY c.category_id", filmId);
        List<Map<String, Object>> actors = jdbc.queryForList(
                "SELECT a.name FROM film_actor fa JOIN actor a ON fa.actor_id = a.actor_id " +
                        "WHERE fa.film_id = ? ORDER BY a.actor_id", filmId);
        long stock = jdbc.queryForObject("SELECT COUNT(*) FROM inventory WHERE film_id = ?", Long.class, filmId);
        long rented = jdbc.queryForObject(
                "SELECT COUNT(*) FROM inventory i JOIN rental r ON r.inventory_id = i.inventory_id " +
                        "WHERE i.film_id = ? AND r.return_date IS NULL AND r.cancelled = 0", Long.class, filmId);
        long flow30d = jdbc.queryForObject(
                "SELECT COUNT(*) FROM inventory i JOIN rental r ON r.inventory_id = i.inventory_id " +
                        "WHERE i.film_id = ? AND r.cancelled = 0 AND r.rental_date >= DATE_SUB(CURDATE(), INTERVAL 30 DAY)", Long.class, filmId);

        Map<String, Object> r = new LinkedHashMap<>();
        r.put("film_id", f.get("film_id"));
        r.put("title", f.get("title"));
        r.put("description", f.get("description"));
        r.put("release_year", f.get("release_year"));
        r.put("rating", f.get("rating"));
        r.put("rental_rate", f.get("rental_rate"));
        r.put("length", f.get("length"));
        r.put("categories", cats.stream().map(x -> x.get("name")).toList());
        r.put("actors", actors.stream().map(x -> x.get("name")).toList());
        r.put("stock", stock);
        r.put("available", Math.max(0, stock - rented));
        r.put("flow30d", flow30d);
        r.put("hot", stock > 0 && flow30d >= stock * 4);
        return r;
    }

    /** 开单弹窗: 客户核对卡搜索（全司口径业务动作：姓名/电话/城市/标签/累计单量，同名可区分） */
    public List<Map<String, Object>> searchOrderCustomers(String keyword) {
        requireEmployeeOrAdmin();
        String like = "%" + (keyword == null ? "" : keyword.trim()) + "%";
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT c.customer_id, c.name, c.phone, ci.city, " +
                        "COUNT(r.rental_id) AS total, MAX(r.rental_date) AS last_date " +
                        "FROM customer c LEFT JOIN address a ON c.address_id = a.address_id LEFT JOIN city ci ON a.city_id = ci.city_id " +
                        "LEFT JOIN rental r ON r.customer_id = c.customer_id AND r.cancelled = 0 " +
                        "WHERE c.name LIKE ? GROUP BY c.customer_id, c.name, c.phone, ci.city " +
                        "ORDER BY total DESC, c.customer_id LIMIT 8", like);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("customer_id", row.get("customer_id"));
            item.put("name", row.get("name"));
            item.put("phone", row.get("phone"));
            item.put("city", row.get("city") == null ? "" : row.get("city"));
            long total = row.get("total") == null ? 0 : ((Number) row.get("total")).longValue();
            item.put("total_rentals", total);
            item.put("last_date", row.get("last_date") == null ? "" : row.get("last_date").toString().substring(0, 10));
            LocalDateTime last = toLdt(row.get("last_date"));
            item.put("tag", customerTag(total, 0, last));
            out.add(item);
        }
        return out;
    }

    /** 开单弹窗: 登记新客户（姓名/电话/城市 → 自动建地址，返回新客户信息；入审计 biz.customer） */
    public Map<String, Object> registerCustomer(String name, String phone, String cityName) {
        requireEmployeeOrAdmin();
        if (name == null || name.isBlank()) throw new IllegalArgumentException("客户姓名不能为空");
        if (phone == null || phone.isBlank() || !phone.matches("^1\\d{10}$")) {
            throw new IllegalArgumentException("请填写 11 位手机号");
        }
        Map<String, Object> cityRow;
        try {
            cityRow = jdbc.queryForMap("SELECT city_id, city FROM city WHERE city = ?", cityName);
        } catch (Exception e) {
            throw new IllegalArgumentException("城市无效，仅支持：上海市/杭州市/南京市/广州市");
        }
        Long cityId = ((Number) cityRow.get("city_id")).longValue();
        // 同名同电话去重（重复登记返回已有客户）
        List<Map<String, Object>> dup = jdbc.queryForList(
                "SELECT customer_id FROM customer WHERE name = ? AND phone = ? LIMIT 1", name, phone);
        if (!dup.isEmpty()) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("customer_id", dup.get(0).get("customer_id"));
            r.put("name", name);
            r.put("phone", phone);
            r.put("city", cityName);
            r.put("existed", true);
            return r;
        }
        // 城市坐标（location 为 NOT NULL，按 4 城对应坐标落 POINT）
        String point = switch (cityName) {
            case "上海市" -> "POINT(121.4737 31.2304)";
            case "杭州市" -> "POINT(120.1551 30.2741)";
            case "南京市" -> "POINT(118.7969 32.0603)";
            case "广州市" -> "POINT(113.2644 23.1291)";
            default -> "POINT(0 0)";
        };
        Long addressId;
        Long customerId;
        try (Connection conn = dataSource.getConnection()) {
            conn.setAutoCommit(false);
            try {
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO address (address, district, city_id, phone, location) VALUES (?, ?, ?, ?, ST_GeomFromText(?))",
                        Statement.RETURN_GENERATED_KEYS)) {
                    ps.setString(1, cityName + "客户登记地址");
                    ps.setString(2, cityName);
                    ps.setLong(3, cityId);
                    ps.setString(4, phone);
                    ps.setString(5, point);
                    ps.executeUpdate();
                    try (ResultSet rs = ps.getGeneratedKeys()) {
                        if (!rs.next()) throw new IllegalStateException("创建地址失败");
                        addressId = rs.getLong(1);
                    }
                }
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO customer (name, phone, address_id, active) VALUES (?, ?, ?, 1)",
                        Statement.RETURN_GENERATED_KEYS)) {
                    ps.setString(1, name.trim());
                    ps.setString(2, phone);
                    ps.setLong(3, addressId);
                    ps.executeUpdate();
                    try (ResultSet rs = ps.getGeneratedKeys()) {
                        if (!rs.next()) throw new IllegalStateException("创建客户失败");
                        customerId = rs.getLong(1);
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
            log.error("registerCustomer fail", e);
            throw new RuntimeException("登记客户失败: " + e.getMessage(), e);
        }
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("customer_id", customerId);
        r.put("name", name.trim());
        r.put("phone", phone);
        r.put("city", cityName);
        r.put("existed", false);
        return r;
    }

    /** 需求5: 员工作废——当天 + 本人 + 未归还；软作废（两表同事务置 1）+ 审计 biz.cancel */
    public Map<String, Object> cancelRentalOrder(Long rentalId) {
        requireEmployeeOrAdmin();
        Long uid = currentUserId();
        if (rentalId == null) throw new IllegalArgumentException("租赁单号不能为空");
        Map<String, Object> row;
        try {
            row = jdbc.queryForMap(
                    "SELECT rental_id, user_id, return_date, rental_date, cancelled FROM rental WHERE rental_id = ?", rentalId);
        } catch (Exception e) {
            throw new IllegalArgumentException("租赁单不存在: " + rentalId);
        }
        if (!isAdmin()) {
            long owner = ((Number) row.get("user_id")).longValue();
            if (owner != uid) throw new SecurityException("只能作废本人经手的订单");
        }
        if (((Number) row.get("cancelled")).intValue() == 1) throw new IllegalArgumentException("该订单已是作废状态");
        if (row.get("return_date") != null) throw new IllegalArgumentException("已归还订单不可作废");
        if (!isAdmin()) {
            LocalDateTime rent = toLdt(row.get("rental_date"));
            if (rent == null || rent.toLocalDate().isBefore(java.time.LocalDate.now())) {
                throw new IllegalArgumentException("仅当天开出的错单可由店员作废，隔天错单请找经理处理");
            }
        }

        String reason = isAdmin() ? "管理员作废" : "店员自行作废（当天错单）";
        try (Connection conn = dataSource.getConnection()) {
            conn.setAutoCommit(false);
            try {
                int n;
                try (PreparedStatement ps = conn.prepareStatement(
                        "UPDATE rental SET cancelled = 1 WHERE rental_id = ? AND cancelled = 0")) {
                    ps.setLong(1, rentalId);
                    n = ps.executeUpdate();
                }
                if (n == 0) throw new IllegalArgumentException("订单状态已变化，请刷新后重试");
                try (PreparedStatement ps = conn.prepareStatement(
                        "UPDATE payment SET cancelled = 1 WHERE rental_id = ?")) {
                    ps.setLong(1, rentalId);
                    ps.executeUpdate();
                }
                // 审计 biz.cancel（同事务：操作人 + 原因 + 目标单号）
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO sys_audit_log (module, action, target_id, target_snapshot, operator_id, operator_username, client_ip, success, created_at) " +
                                "VALUES ('biz', 'cancel', ?, ?, ?, ?, '127.0.0.1', 1, NOW())")) {
                    ps.setString(1, String.valueOf(rentalId));
                    ps.setString(2, "{\"rental_id\":" + rentalId + ",\"reason\":\"" + reason + "\"}");
                    ps.setLong(3, uid);
                    ps.setString(4, usernameOf(uid));
                    ps.executeUpdate();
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
            log.error("cancelRentalOrder fail", e);
            throw new RuntimeException("作废失败: " + e.getMessage(), e);
        }
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("rental_id", rentalId);
        r.put("cancelled", true);
        r.put("reason", reason);
        return r;
    }

    private String usernameOf(Long uid) {
        try {
            return jdbc.queryForObject("SELECT username FROM sys_user WHERE id = ?", String.class, uid);
        } catch (Exception e) {
            return "uid" + uid;
        }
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

    /**
     * 经理 scope 边界校验：指定的 scopeRoot 必须落在本人挂载部门的子树内
     * （挂大区=可切本区城市/部门，挂分公司=看本市，挂销售部=只看本部门），admin 不校验。
     */
    private Long resolveManagerScope(Long deptId) {
        Long myRoot = currentDeptId();
        if (isAdmin()) return (deptId != null && deptId > 0) ? deptId : myRoot;
        if (deptId == null || deptId <= 0) return myRoot;
        List<Long> mine = deptTreeCache.collectWithSubtree(myRoot);
        if (!mine.contains(deptId)) {
            throw new SecurityException("无权查看该范围数据（超出你的管辖区域）");
        }
        return deptId;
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
     * M1~M3: 指定 scope（deptId 为根）的经营总览：今日快报 + KPI + 环比 + 14 天趋势 + 热门影片 + 员工排行
     *        + 分类排行 + 库存健康（原分析台/选品台能力并入，2026-12-17）。
     * C3: period 时间口径 month=本月至今 / last=上月同期 / all=累计。
     */
    public Map<String, Object> managerOverview(Long deptId, String period) {
        requireManagerOrAdmin();
        Long scopeRoot = resolveManagerScope(deptId);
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
                "SELECT COUNT(*) FROM rental WHERE dept_id IN (" + in + ") AND cancelled = 0 AND " + dateCond, Long.class);
        java.math.BigDecimal revenue = jdbc.queryForObject(
                "SELECT COALESCE(SUM(amount), 0) FROM payment WHERE dept_id IN (" + in + ") AND cancelled = 0 AND " + payDateCond,
                java.math.BigDecimal.class);
        long activeCustomers = jdbc.queryForObject(
                "SELECT COUNT(DISTINCT customer_id) FROM rental WHERE dept_id IN (" + in + ") AND cancelled = 0 AND " + dateCond, Long.class);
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
                    "SELECT COUNT(*) FROM rental WHERE dept_id IN (" + in + ") AND cancelled = 0 " +
                            "AND rental_date >= DATE_SUB(DATE_FORMAT(CURDATE(), '%Y-%m-01'), INTERVAL 1 MONTH) " +
                            "AND rental_date < DATE_ADD(DATE_SUB(DATE_FORMAT(CURDATE(), '%Y-%m-01'), INTERVAL 1 MONTH), INTERVAL DAY(CURDATE()) DAY)",
                    Long.class);
            java.math.BigDecimal revenueLast = jdbc.queryForObject(
                    "SELECT COALESCE(SUM(amount), 0) FROM payment WHERE dept_id IN (" + in + ") AND cancelled = 0 " +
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
                        " SELECT DATE(rental_date) AS d, COUNT(*) AS n, 0 AS rev FROM rental WHERE dept_id IN (" + in + ") AND cancelled = 0 " +
                        " AND rental_date >= DATE_SUB(CURDATE(), INTERVAL 14 DAY) GROUP BY DATE(rental_date) " +
                        " UNION ALL " +
                        " SELECT DATE(payment_date) AS d, 0 AS n, SUM(amount) AS rev FROM payment WHERE dept_id IN (" + in + ") AND cancelled = 0 " +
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
                        "JOIN film f ON i.film_id = f.film_id LEFT JOIN payment p ON p.rental_id = r.rental_id AND p.cancelled = 0 " +
                        "WHERE r.dept_id IN (" + in + ") AND r.cancelled = 0 " +
                        "GROUP BY f.film_id, f.title ORDER BY n DESC LIMIT 5");
        r.put("hotFilms", hot);

        // 员工表现排行（当前时间口径，scope 内所有员工，含零单）
        String rentCond = dateCond.replace("rental_date", "r.rental_date");
        List<Map<String, Object>> staffRank = jdbc.queryForList(
                "SELECT u.id, u.nickname, u.username, COUNT(r.rental_id) AS n, COALESCE(SUM(p.amount), 0) AS rev " +
                        "FROM sys_user u " +
                        "JOIN (SELECT DISTINCT user_id FROM sys_user_dept WHERE dept_id IN (" + in + ")) ud ON ud.user_id = u.id " +
                        "LEFT JOIN rental r ON r.user_id = u.id AND r.dept_id IN (" + in + ") AND r.cancelled = 0 AND " + rentCond + " " +
                        "LEFT JOIN payment p ON p.rental_id = r.rental_id AND p.cancelled = 0 " +
                        "GROUP BY u.id, u.nickname, u.username ORDER BY rev DESC, n DESC");
        r.put("staffRank", staffRank);

        // 今日快报（纯展示 4 卡：今日开单/今日收款/超期单/在租单）
        Map<String, Object> today = new LinkedHashMap<>();
        today.put("todayOrders", jdbc.queryForObject(
                "SELECT COUNT(*) FROM rental WHERE dept_id IN (" + in + ") AND cancelled = 0 AND rental_date >= CURDATE()", Long.class));
        today.put("todayRevenue", jdbc.queryForObject(
                "SELECT COALESCE(SUM(amount), 0) FROM payment WHERE dept_id IN (" + in + ") AND cancelled = 0 AND payment_date >= CURDATE()",
                java.math.BigDecimal.class));
        today.put("overdue", jdbc.queryForObject(
                "SELECT COUNT(*) FROM rental WHERE dept_id IN (" + in + ") AND return_date IS NULL AND cancelled = 0 " +
                        "AND DATEDIFF(CURDATE(), DATE(rental_date)) > 7", Long.class));
        today.put("activeRentals", jdbc.queryForObject(
                "SELECT COUNT(*) FROM rental WHERE dept_id IN (" + in + ") AND return_date IS NULL AND cancelled = 0", Long.class));
        r.put("todayBrief", today);

        // T1: 分类排行条（近 12 月，含占比）
        List<Map<String, Object>> catRows = jdbc.queryForList(
                "SELECT c.name, COUNT(r.rental_id) AS n, COALESCE(SUM(p.amount), 0) AS rev " +
                        "FROM rental r JOIN payment p ON p.rental_id = r.rental_id AND p.cancelled = 0 " +
                        "JOIN inventory i ON r.inventory_id = i.inventory_id " +
                        "JOIN film_category fc ON fc.film_id = i.film_id " +
                        "JOIN category c ON c.category_id = fc.category_id " +
                        "WHERE r.dept_id IN (" + in + ") AND r.cancelled = 0 " +
                        "GROUP BY c.category_id, c.name ORDER BY rev DESC");
        double totalCatRev = catRows.stream().mapToDouble(x -> ((java.math.BigDecimal) x.get("rev")).doubleValue()).sum();
        List<Map<String, Object>> catOut = new ArrayList<>();
        for (Map<String, Object> row : catRows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("category", row.get("name"));
            item.put("rentals", row.get("n"));
            item.put("revenue", row.get("rev"));
            item.put("share", totalCatRev > 0 ? Math.round(((java.math.BigDecimal) row.get("rev")).doubleValue() / totalCatRev * 1000) / 10.0 : 0);
            catOut.add(item);
        }
        r.put("categoryRank", catOut);

        // T1: 库存健康（🔥热销/⚠️滞销/💤缺货，scope 口径 30 天流转）
        List<Map<String, Object>> stockRows = jdbc.queryForList(
                "SELECT f.film_id, f.title, f.rental_rate, " +
                        "(SELECT COUNT(*) FROM inventory i WHERE i.film_id = f.film_id) AS stock, " +
                        "(SELECT COUNT(*) FROM inventory i JOIN rental r ON r.inventory_id = i.inventory_id " +
                        " WHERE i.film_id = f.film_id AND r.return_date IS NULL AND r.cancelled = 0 AND r.dept_id IN (" + in + ")) AS rented_out, " +
                        "(SELECT COUNT(*) FROM inventory i JOIN rental r ON r.inventory_id = i.inventory_id " +
                        " WHERE i.film_id = f.film_id AND r.cancelled = 0 AND r.dept_id IN (" + in + ") " +
                        " AND r.rental_date >= DATE_SUB(CURDATE(), INTERVAL 30 DAY)) AS flow30d " +
                        "FROM film f ORDER BY flow30d DESC");
        List<Map<String, Object>> stockOut = new ArrayList<>();
        for (Map<String, Object> row : stockRows) {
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
            else if (flow == 0) flag = "滞销";
            else if (flow >= stock * 4) flag = "热销";
            else flag = "正常";
            item.put("flag", flag);
            stockOut.add(item);
        }
        r.put("stockHealth", stockOut);
        return r;
    }

    /**
     * T4: 部门订单（分页 + 状态筛选 + 日期筛选；金额对经理脱敏 ****，聚合走 daily 接口）。
     * status: all/overdue/active/returned/cancelled；date: yyyy-MM-dd 选日流水。
     */
    public Map<String, Object> managerOrders(Long deptId, int page, int size, String status, String date) {
        requireManagerOrAdmin();
        Long scopeRoot = resolveManagerScope(deptId);
        String in = inList(deptTreeCache.collectWithSubtree(scopeRoot));
        int p = Math.max(1, page);
        int s = Math.min(Math.max(1, size), 100);
        int offset = (p - 1) * s;

        List<String> conds = new ArrayList<>();
        conds.add("r.dept_id IN (" + in + ")");
        String st = status == null ? "all" : status;
        switch (st) {
            case "overdue" -> conds.add("r.return_date IS NULL AND r.cancelled = 0 AND DATEDIFF(CURDATE(), DATE(r.rental_date)) > 7");
            case "active" -> conds.add("r.return_date IS NULL AND r.cancelled = 0 AND DATEDIFF(CURDATE(), DATE(r.rental_date)) <= 7");
            case "returned" -> conds.add("r.return_date IS NOT NULL AND r.cancelled = 0");
            case "cancelled" -> conds.add("r.cancelled = 1");
            default -> conds.add("1 = 1");
        }
        if (date != null && date.matches("\\d{4}-\\d{2}-\\d{2}")) {
            conds.add("DATE(r.rental_date) = '" + date + "'");
        }
        String where = String.join(" AND ", conds);

        long total = jdbc.queryForObject(
                "SELECT COUNT(*) FROM rental r WHERE " + where, Long.class);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT r.rental_id, r.rental_date, r.return_date, r.cancelled, c.name AS customer_name, f.title, " +
                        "p.amount, u.username, p.payment_date " +
                        "FROM rental r JOIN customer c ON r.customer_id = c.customer_id " +
                        "JOIN inventory i ON r.inventory_id = i.inventory_id JOIN film f ON i.film_id = f.film_id " +
                        "LEFT JOIN payment p ON p.rental_id = r.rental_id " +
                        "JOIN sys_user u ON r.user_id = u.id " +
                        "WHERE " + where + " ORDER BY r.rental_id DESC LIMIT ? OFFSET ?", s, offset);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("rental_id", row.get("rental_id"));
            item.put("customer_name", row.get("customer_name"));
            item.put("film_title", row.get("title"));
            item.put("amount", "****");
            item.put("operator", row.get("username"));
            item.put("rental_date", row.get("rental_date") == null ? "" : row.get("rental_date").toString().substring(0, 16));
            item.put("payment_date", row.get("payment_date") == null ? "" : row.get("payment_date").toString().substring(0, 16));
            item.put("return_date", row.get("return_date") == null ? "" : row.get("return_date").toString().substring(0, 16));
            item.put("cancelled", row.get("cancelled"));
            Map<String, Object> ost = orderStatusOf(row);
            item.put("status", ost.get("status"));
            item.put("overdue_days", ost.get("overdue_days"));
            out.add(item);
        }
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("total", total);
        r.put("page", p);
        r.put("orders", out);
        return r;
    }

    /** T4: 当日对账（选日 → 当日合计卡 + 按员工小计） */
    public Map<String, Object> managerOrdersDaily(Long deptId, String date) {
        requireManagerOrAdmin();
        Long scopeRoot = resolveManagerScope(deptId);
        String in = inList(deptTreeCache.collectWithSubtree(scopeRoot));
        String d = (date == null || !date.matches("\\d{4}-\\d{2}-\\d{2}")) ? "CURDATE()" : "'" + date + "'";

        Map<String, Object> sum = new LinkedHashMap<>();
        sum.put("orders", jdbc.queryForObject(
                "SELECT COUNT(*) FROM rental WHERE dept_id IN (" + in + ") AND cancelled = 0 AND DATE(rental_date) = " + d, Long.class));
        sum.put("revenue", jdbc.queryForObject(
                "SELECT COALESCE(SUM(amount), 0) FROM payment WHERE dept_id IN (" + in + ") AND cancelled = 0 AND DATE(payment_date) = " + d,
                java.math.BigDecimal.class));
        sum.put("cancelled", jdbc.queryForObject(
                "SELECT COUNT(*) FROM rental WHERE dept_id IN (" + in + ") AND cancelled = 1 AND DATE(rental_date) = " + d, Long.class));

        List<Map<String, Object>> byStaff = jdbc.queryForList(
                "SELECT u.id, u.nickname, u.username, COUNT(r.rental_id) AS n, COALESCE(SUM(p.amount), 0) AS rev " +
                        "FROM sys_user u " +
                        "JOIN rental r ON r.user_id = u.id AND r.dept_id IN (" + in + ") AND r.cancelled = 0 AND DATE(r.rental_date) = " + d + " " +
                        "LEFT JOIN payment p ON p.rental_id = r.rental_id AND p.cancelled = 0 " +
                        "GROUP BY u.id, u.nickname, u.username ORDER BY rev DESC");
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("date", date);
        r.put("summary", sum);
        r.put("byStaff", byStaff);
        return r;
    }

    /** 需求5: 经理兜底作废——本 scope + 未归还（不限天）+ 必填原因下拉；两表同事务置 1 + 审计 biz.cancel */
    public Map<String, Object> managerCancelOrder(Long rentalId, String reason) {
        requireManagerOrAdmin();
        Long uid = currentUserId();
        if (rentalId == null) throw new IllegalArgumentException("租赁单号不能为空");
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("请选择作废原因");
        }
        List<String> allowed = List.of("选错客户", "选错影片", "重复开单", "金额错误", "其他");
        if (!allowed.contains(reason)) {
            throw new IllegalArgumentException("作废原因无效");
        }
        Map<String, Object> row;
        try {
            row = jdbc.queryForMap(
                    "SELECT rental_id, dept_id, return_date, cancelled FROM rental WHERE rental_id = ?", rentalId);
        } catch (Exception e) {
            throw new IllegalArgumentException("租赁单不存在: " + rentalId);
        }
        // 范围校验：订单必须落在本人管辖 scope 内（admin 兜底不限）
        if (!isAdmin()) {
            List<Long> mine = deptTreeCache.collectWithSubtree(currentDeptId());
            Object deptId = row.get("dept_id");
            if (deptId == null || !mine.contains(((Number) deptId).longValue())) {
                throw new SecurityException("该订单不在你的管辖范围内");
            }
        }
        if (((Number) row.get("cancelled")).intValue() == 1) throw new IllegalArgumentException("该订单已是作废状态");
        if (row.get("return_date") != null) throw new IllegalArgumentException("已归还订单不可作废");

        String reasonFull = isAdmin() ? ("管理员作废：" + reason) : ("经理兜底作废：" + reason);
        try (Connection conn = dataSource.getConnection()) {
            conn.setAutoCommit(false);
            try {
                int n;
                try (PreparedStatement ps = conn.prepareStatement(
                        "UPDATE rental SET cancelled = 1 WHERE rental_id = ? AND cancelled = 0")) {
                    ps.setLong(1, rentalId);
                    n = ps.executeUpdate();
                }
                if (n == 0) throw new IllegalArgumentException("订单状态已变化，请刷新后重试");
                try (PreparedStatement ps = conn.prepareStatement(
                        "UPDATE payment SET cancelled = 1 WHERE rental_id = ?")) {
                    ps.setLong(1, rentalId);
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO sys_audit_log (module, action, target_id, target_snapshot, operator_id, operator_username, client_ip, success, created_at) " +
                                "VALUES ('biz', 'cancel', ?, ?, ?, ?, '127.0.0.1', 1, NOW())")) {
                    ps.setString(1, String.valueOf(rentalId));
                    ps.setString(2, "{\"rental_id\":" + rentalId + ",\"reason\":\"" + reasonFull + "\"}");
                    ps.setLong(3, uid);
                    ps.setString(4, usernameOf(uid));
                    ps.executeUpdate();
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
            log.error("managerCancelOrder fail", e);
            throw new RuntimeException("作废失败: " + e.getMessage(), e);
        }
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("rental_id", rentalId);
        r.put("cancelled", true);
        r.put("reason", reasonFull);
        return r;
    }

    /** T2: 下属对比（scope 的直属子部门三列对比：笔数/营收/客单价/超期数，时间口径同经营条） */
    public Map<String, Object> managerSubordinateCompare(Long deptId, String period) {
        requireManagerOrAdmin();
        Long scopeRoot = resolveManagerScope(deptId);

        String p = period == null ? "month" : period;
        String dateCond;
        switch (p) {
            case "last" -> dateCond = "r.rental_date >= DATE_SUB(DATE_FORMAT(CURDATE(), '%Y-%m-01'), INTERVAL 1 MONTH) " +
                    "AND r.rental_date < DATE_ADD(DATE_SUB(DATE_FORMAT(CURDATE(), '%Y-%m-01'), INTERVAL 1 MONTH), INTERVAL DAY(CURDATE()) DAY)";
            case "all" -> dateCond = "1 = 1";
            default -> dateCond = "r.rental_date >= DATE_FORMAT(CURDATE(), '%Y-%m-01')";
        }

        // 直属子部门逐部门聚合（部门数 ≤ 5，N+1 可接受）
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, name FROM sys_dept WHERE parent_id = ? AND status = 'ACTIVE' ORDER BY id", scopeRoot);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Long childId = ((Number) row.get("id")).longValue();
            List<Long> childDepts = deptTreeCache.collectWithSubtree(childId);
            String cin = inList(childDepts);
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("deptId", childId);
            item.put("deptName", row.get("name"));
            long n = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM rental r WHERE r.dept_id IN (" + cin + ") AND r.cancelled = 0 AND " + dateCond, Long.class);
            java.math.BigDecimal rev = jdbc.queryForObject(
                    "SELECT COALESCE(SUM(p.amount), 0) FROM payment p JOIN rental r ON p.rental_id = r.rental_id " +
                            "WHERE p.dept_id IN (" + cin + ") AND p.cancelled = 0 AND " + dateCond.replace("r.rental_date", "p.payment_date"),
                    java.math.BigDecimal.class);
            long overdue = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM rental r WHERE r.dept_id IN (" + cin + ") AND r.return_date IS NULL AND r.cancelled = 0 " +
                            "AND DATEDIFF(CURDATE(), DATE(r.rental_date)) > 7", Long.class);
            item.put("rentals", n);
            item.put("revenue", rev);
            item.put("avgAmount", n > 0 ? Math.round(rev.doubleValue() / n * 100) / 100.0 : 0);
            item.put("overdue", overdue);
            out.add(item);
        }
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("scopeName", jdbc.queryForObject("SELECT name FROM sys_dept WHERE id = ?", String.class, scopeRoot));
        r.put("scopeDeptId", scopeRoot);
        r.put("period", p);
        r.put("departments", out);
        return r;
    }

    /** T3: 员工表现排行（名次/姓名/单量/营收/客单价/环比） */
    public Map<String, Object> managerStaffRank(Long deptId, String period) {
        requireManagerOrAdmin();
        Long scopeRoot = resolveManagerScope(deptId);
        String in = inList(deptTreeCache.collectWithSubtree(scopeRoot));

        String p = period == null ? "month" : period;
        String dateCond;
        switch (p) {
            case "last" -> dateCond = "r.rental_date >= DATE_SUB(DATE_FORMAT(CURDATE(), '%Y-%m-01'), INTERVAL 1 MONTH) " +
                    "AND r.rental_date < DATE_ADD(DATE_SUB(DATE_FORMAT(CURDATE(), '%Y-%m-01'), INTERVAL 1 MONTH), INTERVAL DAY(CURDATE()) DAY)";
            case "all" -> dateCond = "1 = 1";
            default -> dateCond = "r.rental_date >= DATE_FORMAT(CURDATE(), '%Y-%m-01')";
        }
        // 上月同期（环比）
        String lastCond = "r.rental_date >= DATE_SUB(DATE_FORMAT(CURDATE(), '%Y-%m-01'), INTERVAL 1 MONTH) " +
                "AND r.rental_date < DATE_ADD(DATE_SUB(DATE_FORMAT(CURDATE(), '%Y-%m-01'), INTERVAL 1 MONTH), INTERVAL DAY(CURDATE()) DAY)";

        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT u.id, u.nickname, u.username, " +
                        "COUNT(r.rental_id) AS n, COALESCE(SUM(p.amount), 0) AS rev, " +
                        "COALESCE((SELECT COUNT(*) FROM rental r2 WHERE r2.user_id = u.id AND r2.dept_id IN (" + in + ") " +
                        " AND r2.cancelled = 0 AND " + lastCond.replace("r.rental_date", "r2.rental_date") + "), 0) AS n_last " +
                        "FROM sys_user u " +
                        "JOIN (SELECT DISTINCT user_id FROM sys_user_dept WHERE dept_id IN (" + in + ")) ud ON ud.user_id = u.id " +
                        "LEFT JOIN rental r ON r.user_id = u.id AND r.dept_id IN (" + in + ") AND r.cancelled = 0 AND " + dateCond + " " +
                        "LEFT JOIN payment p ON p.rental_id = r.rental_id AND p.cancelled = 0 " +
                        "GROUP BY u.id, u.nickname, u.username ORDER BY rev DESC, n DESC");
        List<Map<String, Object>> out = new ArrayList<>();
        int rank = 0;
        for (Map<String, Object> row : rows) {
            rank++;
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("rank", rank);
            item.put("userId", row.get("id"));
            item.put("nickname", row.get("nickname"));
            item.put("username", row.get("username"));
            long n = ((Number) row.get("n")).longValue();
            java.math.BigDecimal rev = (java.math.BigDecimal) row.get("rev");
            item.put("rentals", n);
            item.put("revenue", rev);
            item.put("avgAmount", n > 0 ? Math.round(rev.doubleValue() / n * 100) / 100.0 : 0);
            long nLast = ((Number) row.get("n_last")).longValue();
            item.put("mom", nLast > 0 ? Math.round((n - nLast) * 1000.0 / nLast) / 10.0 : 0);
            out.add(item);
        }
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("period", p);
        r.put("staff", out);
        return r;
    }

    /** T3: 员工明细弹窗（近 14 天日趋势 + 经手超期数） */
    public Map<String, Object> managerStaffDetail(Long deptId, Long userId) {
        requireManagerOrAdmin();
        Long scopeRoot = resolveManagerScope(deptId);
        String in = inList(deptTreeCache.collectWithSubtree(scopeRoot));
        if (userId == null) throw new IllegalArgumentException("员工编号不能为空");
        // 越权校验：该员工必须挂载在 scope 内
        Integer inScope = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sys_user_dept WHERE user_id = ? AND dept_id IN (" + in + ")", Integer.class, userId);
        if (inScope == null || inScope == 0) throw new SecurityException("该员工不在你的管辖范围内");

        Map<String, Object> u = jdbc.queryForMap(
                "SELECT id, username, nickname FROM sys_user WHERE id = ?", userId);
        List<Map<String, Object>> trend = jdbc.queryForList(
                "SELECT DATE(rental_date) AS d, COUNT(*) AS n FROM rental " +
                        "WHERE user_id = ? AND dept_id IN (" + in + ") AND cancelled = 0 " +
                        "AND rental_date >= DATE_SUB(CURDATE(), INTERVAL 14 DAY) GROUP BY DATE(rental_date) ORDER BY d",
                userId);
        long overdue = jdbc.queryForObject(
                "SELECT COUNT(*) FROM rental WHERE user_id = ? AND dept_id IN (" + in + ") " +
                        "AND return_date IS NULL AND cancelled = 0 AND DATEDIFF(CURDATE(), DATE(rental_date)) > 7",
                Long.class, userId);
        long active = jdbc.queryForObject(
                "SELECT COUNT(*) FROM rental WHERE user_id = ? AND dept_id IN (" + in + ") " +
                        "AND return_date IS NULL AND cancelled = 0 AND DATEDIFF(CURDATE(), DATE(rental_date)) <= 7",
                Long.class, userId);

        Map<String, Object> r = new LinkedHashMap<>();
        r.put("user", u);
        r.put("trend14d", trend);
        r.put("overdueCount", overdue);
        r.put("activeCount", active);
        return r;
    }

    /** T5: 部门客户（scope 内客户按租赁次数排序，电话完整展示（催还/售后联系刚需），金额不展示） */
    public Map<String, Object> managerCustomers(Long deptId, int page, int size) {
        requireManagerOrAdmin();
        Long scopeRoot = resolveManagerScope(deptId);
        String in = inList(deptTreeCache.collectWithSubtree(scopeRoot));
        int p = Math.max(1, page);
        int s = Math.min(Math.max(1, size), 100);
        int offset = (p - 1) * s;

        long total = jdbc.queryForObject(
                "SELECT COUNT(*) FROM (SELECT customer_id FROM rental WHERE dept_id IN (" + in + ") AND cancelled = 0 GROUP BY customer_id) t", Long.class);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT t.customer_id, c.name, c.phone, t.total, t.last_date, t.recent90 " +
                        "FROM (SELECT customer_id, COUNT(*) AS total, MAX(rental_date) AS last_date, " +
                        "      SUM(rental_date >= DATE_SUB(NOW(), INTERVAL 90 DAY)) AS recent90 " +
                        "      FROM rental WHERE dept_id IN (" + in + ") AND cancelled = 0 GROUP BY customer_id) t " +
                        "JOIN customer c ON c.customer_id = t.customer_id " +
                        "ORDER BY t.total DESC LIMIT " + s + " OFFSET " + offset);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("customer_id", row.get("customer_id"));
            item.put("name", row.get("name"));
            item.put("phone", row.get("phone"));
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

    /** T5: 客户详情（scope 口径：标签/累计消费/常用分类/电话/最近租赁） */
    public Map<String, Object> managerCustomerDetail(Long deptId, Long customerId) {
        requireManagerOrAdmin();
        Long scopeRoot = resolveManagerScope(deptId);
        String in = inList(deptTreeCache.collectWithSubtree(scopeRoot));
        if (customerId == null) throw new IllegalArgumentException("客户编号不能为空");

        // scope 内是否有该客户租赁记录（无记录则越权）
        Integer scoped = jdbc.queryForObject(
                "SELECT COUNT(*) FROM rental WHERE customer_id = ? AND dept_id IN (" + in + ") AND cancelled = 0",
                Integer.class, customerId);
        if (scoped == null || scoped == 0) throw new SecurityException("该客户不在你的管辖范围内");

        Map<String, Object> c;
        try {
            c = jdbc.queryForMap(
                    "SELECT c.customer_id, c.name, c.phone, ci.city FROM customer c " +
                            "LEFT JOIN address a ON c.address_id = a.address_id LEFT JOIN city ci ON a.city_id = ci.city_id " +
                            "WHERE c.customer_id = ?", customerId);
        } catch (Exception e) {
            throw new IllegalArgumentException("客户不存在: " + customerId);
        }

        Map<String, Object> agg = jdbc.queryForMap(
                "SELECT COUNT(*) AS total, COALESCE(SUM(p.amount), 0) AS spent, MAX(r.rental_date) AS last_date, " +
                        "COALESCE(SUM(r.rental_date >= DATE_SUB(NOW(), INTERVAL 90 DAY)), 0) AS recent90 " +
                        "FROM rental r LEFT JOIN payment p ON p.rental_id = r.rental_id AND p.cancelled = 0 " +
                        "WHERE r.customer_id = ? AND r.cancelled = 0 AND r.dept_id IN (" + in + ")",
                customerId);

        List<Map<String, Object>> cats = jdbc.queryForList(
                "SELECT c2.name, COUNT(r.rental_id) AS n FROM rental r " +
                        "JOIN inventory i ON r.inventory_id = i.inventory_id " +
                        "JOIN film_category fc ON fc.film_id = i.film_id JOIN category c2 ON c2.category_id = fc.category_id " +
                        "WHERE r.customer_id = ? AND r.cancelled = 0 AND r.dept_id IN (" + in + ") " +
                        "GROUP BY c2.category_id, c2.name ORDER BY n DESC LIMIT 3", customerId);
        List<String> favCats = new ArrayList<>();
        for (Map<String, Object> cr : cats) favCats.add(String.valueOf(cr.get("name")));

        List<Map<String, Object>> recRows = jdbc.queryForList(
                "SELECT r.rental_id, r.rental_date, r.return_date, r.cancelled, f.title " +
                        "FROM rental r JOIN inventory i ON r.inventory_id = i.inventory_id JOIN film f ON i.film_id = f.film_id " +
                        "WHERE r.customer_id = ? AND r.cancelled = 0 AND r.dept_id IN (" + in + ") " +
                        "ORDER BY r.rental_date DESC LIMIT 5", customerId);
        List<Map<String, Object>> recent = new ArrayList<>();
        for (Map<String, Object> rr : recRows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("rental_id", rr.get("rental_id"));
            item.put("film_title", rr.get("title"));
            item.put("rental_date", rr.get("rental_date") == null ? "" : rr.get("rental_date").toString().substring(0, 10));
            item.put("status", orderStatusOf(rr).get("status"));
            recent.add(item);
        }

        long total = ((Number) agg.get("total")).longValue();
        long recent90 = ((Number) agg.get("recent90")).longValue();
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("customer_id", c.get("customer_id"));
        info.put("name", c.get("name"));
        info.put("phone", c.get("phone"));
        info.put("city", c.get("city") == null ? "" : c.get("city"));
        info.put("tag", customerTag(total, recent90, toLdt(agg.get("last_date"))));
        info.put("total_rentals", total);
        info.put("total_spent", agg.get("spent"));
        info.put("fav_categories", favCats);
        info.put("last_date", agg.get("last_date") == null ? "" : agg.get("last_date").toString().substring(0, 10));

        Map<String, Object> r = new LinkedHashMap<>();
        r.put("customer", info);
        r.put("recent", recent);
        return r;
    }

    /** T6: 影片目录（公司目录 + scope 热度标记，分页） */
    public Map<String, Object> managerFilmsCatalog(Long deptId, String keyword, int page, int size) {
        requireManagerOrAdmin();
        Long scopeRoot = resolveManagerScope(deptId);
        String in = inList(deptTreeCache.collectWithSubtree(scopeRoot));
        String like = "%" + (keyword == null ? "" : keyword.trim()) + "%";
        int p = Math.max(1, page);
        int s = Math.min(Math.max(1, size), 100);
        int offset = (p - 1) * s;

        long total = jdbc.queryForObject(
                "SELECT COUNT(*) FROM film f WHERE f.title LIKE ?", Long.class, like);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT f.film_id, f.title, f.release_year, f.rating, f.rental_rate, " +
                        "(SELECT c.name FROM film_category fc JOIN category c ON fc.category_id = c.category_id " +
                        " WHERE fc.film_id = f.film_id ORDER BY c.category_id LIMIT 1) AS category_name, " +
                        "(SELECT COUNT(*) FROM inventory i WHERE i.film_id = f.film_id) AS total_stock, " +
                        "(SELECT COUNT(*) FROM inventory i JOIN rental r ON r.inventory_id = i.inventory_id " +
                        " WHERE i.film_id = f.film_id AND r.return_date IS NULL AND r.cancelled = 0 AND r.dept_id IN (" + in + ")) AS rented_out, " +
                        "(SELECT COUNT(*) FROM inventory i JOIN rental r ON r.inventory_id = i.inventory_id " +
                        " WHERE i.film_id = f.film_id AND r.cancelled = 0 AND r.dept_id IN (" + in + ") " +
                        " AND r.rental_date >= DATE_SUB(CURDATE(), INTERVAL 30 DAY)) AS flow30d " +
                        "FROM film f WHERE f.title LIKE ? " +
                        "ORDER BY f.film_id DESC LIMIT ? OFFSET ?", like, s, offset);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("film_id", row.get("film_id"));
            item.put("title", row.get("title"));
            item.put("release_year", row.get("release_year"));
            item.put("category", row.get("category_name"));
            item.put("rating", row.get("rating"));
            item.put("rental_rate", row.get("rental_rate"));
            long stock = ((Number) row.get("total_stock")).longValue();
            long rented = ((Number) row.get("rented_out")).longValue();
            long flow = ((Number) row.get("flow30d")).longValue();
            item.put("stock", stock);
            item.put("available", Math.max(0, stock - rented));
            item.put("flow30d", flow);
            item.put("hot", flow >= stock * 4 && stock > 0);
            out.add(item);
        }
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("total", total);
        r.put("page", p);
        r.put("films", out);
        return r;
    }

}
