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

    public BizViewService(@Qualifier("jdbcTemplate") JdbcTemplate jdbc, DataSource dataSource) {
        this.jdbc = jdbc;
        this.dataSource = dataSource;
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
            String tag;
            if (totalR >= 30) tag = "常客";
            else if (recent90 >= 3) tag = "活跃";
            else if (last != null && last.isBefore(LocalDateTime.now().minusDays(90))) tag = "待唤醒";
            else tag = "普通";
            item.put("tag", tag);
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

        // 目标：部门配置优先，否则上月同期 × 1.1
        Long target = null;
        try {
            target = jdbc.queryForObject(
                    "SELECT monthly_target_rentals FROM sys_dept WHERE id = ?", Long.class, currentDeptId());
        } catch (Exception ignore) {
        }
        if (target == null || target <= 0) {
            long lastPeriod = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM rental WHERE user_id = ? " +
                            "AND rental_date >= DATE_SUB(DATE_FORMAT(CURDATE(), '%Y-%m-01'), INTERVAL 1 MONTH) " +
                            "AND rental_date < DATE_ADD(DATE_SUB(DATE_FORMAT(CURDATE(), '%Y-%m-01'), INTERVAL 1 MONTH), INTERVAL DAY(CURDATE()) DAY)",
                    Long.class, uid);
            target = Math.max(1, Math.round(lastPeriod * 1.1));
        }
        int completion = (int) Math.min(999, Math.round(monthRentals * 100.0 / target));

        Map<String, Object> r = new LinkedHashMap<>();
        r.put("monthRentals", monthRentals);
        r.put("monthRevenue", monthRevenue);
        r.put("target", target);
        r.put("completion", completion);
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
}
