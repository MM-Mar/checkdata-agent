package com.checkdata.agent.sys.controller;

import com.checkdata.agent.common.R;
import com.checkdata.agent.common.audit.AuditLog;
import com.checkdata.agent.sys.service.BizViewService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 角色业务视图接口（业务化优化）。
 * 员工工作台：开单/归还/待办/我的客户/业绩；经理经营台：scope 总览/订单/客户。
 * 角色组织瘦身（2026-12-17）：分析师/市场接口随角色删除。
 */
@RestController
@RequestMapping("/data/biz")
@RequiredArgsConstructor
public class BizViewController {

    private final BizViewService bizViewService;

    @GetMapping("/employee/workbench")
    public R<Map<String, Object>> employeeWorkbench() {
        try {
            return R.ok(bizViewService.employeeWorkbench());
        } catch (IllegalArgumentException | SecurityException e) {
            return R.forbidden(e.getMessage());
        } catch (Exception e) {
            return R.fail(e.getMessage());
        }
    }

    @GetMapping("/employee/tasks")
    public R<Map<String, Object>> employeeTasks() {
        try {
            return R.ok(bizViewService.employeeTasks());
        } catch (IllegalArgumentException | SecurityException e) {
            return R.forbidden(e.getMessage());
        } catch (Exception e) {
            return R.fail(e.getMessage());
        }
    }

    @GetMapping("/employee/customers")
    public R<Map<String, Object>> employeeCustomers(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        try {
            return R.ok(bizViewService.employeeCustomers(page, size));
        } catch (IllegalArgumentException | SecurityException e) {
            return R.forbidden(e.getMessage());
        } catch (Exception e) {
            return R.fail(e.getMessage());
        }
    }

    @GetMapping("/employee/perf")
    public R<Map<String, Object>> employeePerf() {
        try {
            return R.ok(bizViewService.employeePerf());
        } catch (IllegalArgumentException | SecurityException e) {
            return R.forbidden(e.getMessage());
        } catch (Exception e) {
            return R.fail(e.getMessage());
        }
    }

    @GetMapping("/employee/films")
    public R<List<Map<String, Object>>> filmsForOrder(@RequestParam(required = false) String keyword) {
        try {
            return R.ok(bizViewService.filmsForOrder(keyword));
        } catch (IllegalArgumentException | SecurityException e) {
            return R.forbidden(e.getMessage());
        } catch (Exception e) {
            return R.fail(e.getMessage());
        }
    }

    @PostMapping("/employee/orders")
    @AuditLog(module = "biz", action = "order")
    public R<Map<String, Object>> createOrder(@RequestBody Map<String, Object> body) {
        try {
            Long customerId = toLong(body.get("customer_id"));
            Long filmId = toLong(body.get("film_id"));
            return R.ok(bizViewService.createRentalOrder(customerId, filmId));
        } catch (IllegalArgumentException | SecurityException e) {
            return R.forbidden(e.getMessage());
        } catch (Exception e) {
            return R.fail(e.getMessage());
        }
    }

    @PutMapping("/employee/orders/{rentalId}/return")
    @AuditLog(module = "biz", action = "return")
    public R<Map<String, Object>> returnOrder(@PathVariable Long rentalId) {
        try {
            return R.ok(bizViewService.returnRental(rentalId));
        } catch (IllegalArgumentException | SecurityException e) {
            return R.forbidden(e.getMessage());
        } catch (Exception e) {
            return R.fail(e.getMessage());
        }
    }

    // ==================== 员工工作台 5 导航页（2026-12-17 重构） ====================

    /** 导航页3: 我的订单（含已作废） */
    @GetMapping("/employee/orders")
    public R<Map<String, Object>> employeeOrders(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        try {
            return R.ok(bizViewService.employeeOrders(page, size));
        } catch (IllegalArgumentException | SecurityException e) {
            return R.forbidden(e.getMessage());
        } catch (Exception e) {
            return R.fail(e.getMessage());
        }
    }

    /** 导航页3: 订单详情（含该客户历史租赁 + 作废入口） */
    @GetMapping("/employee/orders/{rentalId}/detail")
    public R<Map<String, Object>> employeeOrderDetail(@PathVariable Long rentalId) {
        try {
            return R.ok(bizViewService.employeeOrderDetail(rentalId));
        } catch (IllegalArgumentException | SecurityException e) {
            return R.forbidden(e.getMessage());
        } catch (Exception e) {
            return R.fail(e.getMessage());
        }
    }

    /** 需求5: 员工作废（当天+本人+未归还，软作废留痕；审计在服务内与业务同事务写 biz.cancel） */
    @PutMapping("/employee/orders/{rentalId}/cancel")
    public R<Map<String, Object>> cancelOrder(@PathVariable Long rentalId) {
        try {
            return R.ok(bizViewService.cancelRentalOrder(rentalId));
        } catch (IllegalArgumentException | SecurityException e) {
            return R.forbidden(e.getMessage());
        } catch (Exception e) {
            return R.fail(e.getMessage());
        }
    }

    /** 导航页4: 我的客户详情（标签/累计消费/常用分类/电话/最近租赁） */
    @GetMapping("/employee/customers/{customerId}/detail")
    public R<Map<String, Object>> employeeCustomerDetail(@PathVariable Long customerId) {
        try {
            return R.ok(bizViewService.employeeCustomerDetail(customerId));
        } catch (IllegalArgumentException | SecurityException e) {
            return R.forbidden(e.getMessage());
        } catch (Exception e) {
            return R.fail(e.getMessage());
        }
    }

    /** 开单弹窗: 客户核对卡搜索（全司口径业务动作，姓名/电话/城市/标签/累计单量） */
    @GetMapping("/employee/customers/search")
    public R<List<Map<String, Object>>> searchOrderCustomers(@RequestParam(required = false) String keyword) {
        try {
            return R.ok(bizViewService.searchOrderCustomers(keyword));
        } catch (IllegalArgumentException | SecurityException e) {
            return R.forbidden(e.getMessage());
        } catch (Exception e) {
            return R.fail(e.getMessage());
        }
    }

    /** 开单弹窗: 登记新客户（姓名/电话/城市 → 自动建地址，入审计） */
    @PostMapping("/employee/customers")
    @AuditLog(module = "biz", action = "customer")
    public R<Map<String, Object>> registerCustomer(@RequestBody Map<String, Object> body) {
        try {
            return R.ok(bizViewService.registerCustomer(
                    body == null ? null : (String) body.get("name"),
                    body == null ? null : (String) body.get("phone"),
                    body == null ? null : (String) body.get("city")));
        } catch (IllegalArgumentException | SecurityException e) {
            return R.forbidden(e.getMessage());
        } catch (Exception e) {
            return R.fail(e.getMessage());
        }
    }

    /** 导航页5: 影片目录（片名/分类/评级/费率/在架库存/热度） */
    @GetMapping("/employee/films/catalog")
    public R<Map<String, Object>> filmsCatalog(
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        try {
            return R.ok(bizViewService.filmsCatalog(keyword, page, size));
        } catch (IllegalArgumentException | SecurityException e) {
            return R.forbidden(e.getMessage());
        } catch (Exception e) {
            return R.fail(e.getMessage());
        }
    }

    /** 导航页5: 影片卡片 */
    @GetMapping("/employee/films/{filmId}/card")
    public R<Map<String, Object>> filmCard(@PathVariable Long filmId) {
        try {
            return R.ok(bizViewService.filmCard(filmId));
        } catch (IllegalArgumentException | SecurityException e) {
            return R.forbidden(e.getMessage());
        } catch (Exception e) {
            return R.fail(e.getMessage());
        }
    }

    // ==================== 经理经营台 ====================

    @GetMapping("/manager/scopes")
    public R<Map<String, Object>> managerScopes() {
        try {
            return R.ok(bizViewService.managerScopes());
        } catch (IllegalArgumentException | SecurityException e) {
            return R.forbidden(e.getMessage());
        } catch (Exception e) {
            return R.fail(e.getMessage());
        }
    }

    @GetMapping("/manager/overview")
    public R<Map<String, Object>> managerOverview(
            @RequestParam(required = false) Long deptId,
            @RequestParam(required = false) String period) {
        try {
            return R.ok(bizViewService.managerOverview(deptId, period));
        } catch (IllegalArgumentException | SecurityException e) {
            return R.forbidden(e.getMessage());
        } catch (Exception e) {
            return R.fail(e.getMessage());
        }
    }

    @GetMapping("/manager/orders")
    public R<Map<String, Object>> managerOrders(
            @RequestParam(required = false) Long deptId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String date) {
        try {
            return R.ok(bizViewService.managerOrders(deptId, page, size, status, date));
        } catch (IllegalArgumentException | SecurityException e) {
            return R.forbidden(e.getMessage());
        } catch (Exception e) {
            return R.fail(e.getMessage());
        }
    }

    /** T4: 当日对账（选日 → 当日合计卡 + 按员工小计） */
    @GetMapping("/manager/orders/daily")
    public R<Map<String, Object>> managerOrdersDaily(
            @RequestParam(required = false) Long deptId,
            @RequestParam(required = false) String date) {
        try {
            return R.ok(bizViewService.managerOrdersDaily(deptId, date));
        } catch (IllegalArgumentException | SecurityException e) {
            return R.forbidden(e.getMessage());
        } catch (Exception e) {
            return R.fail(e.getMessage());
        }
    }

    /** 需求5: 经理兜底作废（本 scope + 未归还 + 必填原因；审计 biz.cancel 在服务内同事务写入） */
    @PutMapping("/manager/orders/{rentalId}/cancel")
    public R<Map<String, Object>> managerCancelOrder(
            @PathVariable Long rentalId,
            @RequestBody(required = false) Map<String, Object> body) {
        try {
            return R.ok(bizViewService.managerCancelOrder(rentalId,
                    body == null ? null : (String) body.get("reason")));
        } catch (IllegalArgumentException | SecurityException e) {
            return R.forbidden(e.getMessage());
        } catch (Exception e) {
            return R.fail(e.getMessage());
        }
    }

    /** T2: 下属对比（大区→分公司 / 分公司→销售部；销售部 scope 无子部门返回空列表） */
    @GetMapping("/manager/subordinate-compare")
    public R<Map<String, Object>> managerSubordinateCompare(
            @RequestParam(required = false) Long deptId,
            @RequestParam(required = false) String period) {
        try {
            return R.ok(bizViewService.managerSubordinateCompare(deptId, period));
        } catch (IllegalArgumentException | SecurityException e) {
            return R.forbidden(e.getMessage());
        } catch (Exception e) {
            return R.fail(e.getMessage());
        }
    }

    /** T3: 员工表现排行（名次/姓名/单量/营收/客单价/环比） */
    @GetMapping("/manager/staff-rank")
    public R<Map<String, Object>> managerStaffRank(
            @RequestParam(required = false) Long deptId,
            @RequestParam(required = false) String period) {
        try {
            return R.ok(bizViewService.managerStaffRank(deptId, period));
        } catch (IllegalArgumentException | SecurityException e) {
            return R.forbidden(e.getMessage());
        } catch (Exception e) {
            return R.fail(e.getMessage());
        }
    }

    /** T3: 员工明细弹窗（日趋势 + 经手超期数） */
    @GetMapping("/manager/staff/{userId}/detail")
    public R<Map<String, Object>> managerStaffDetail(
            @RequestParam(required = false) Long deptId,
            @PathVariable Long userId) {
        try {
            return R.ok(bizViewService.managerStaffDetail(deptId, userId));
        } catch (IllegalArgumentException | SecurityException e) {
            return R.forbidden(e.getMessage());
        } catch (Exception e) {
            return R.fail(e.getMessage());
        }
    }

    /** T5: 客户详情（scope 口径） */
    @GetMapping("/manager/customers/{customerId}/detail")
    public R<Map<String, Object>> managerCustomerDetail(
            @RequestParam(required = false) Long deptId,
            @PathVariable Long customerId) {
        try {
            return R.ok(bizViewService.managerCustomerDetail(deptId, customerId));
        } catch (IllegalArgumentException | SecurityException e) {
            return R.forbidden(e.getMessage());
        } catch (Exception e) {
            return R.fail(e.getMessage());
        }
    }

    /** T6: 影片目录（公司目录 + scope 热销标记） */
    @GetMapping("/manager/films/catalog")
    public R<Map<String, Object>> managerFilmsCatalog(
            @RequestParam(required = false) Long deptId,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        try {
            return R.ok(bizViewService.managerFilmsCatalog(deptId, keyword, page, size));
        } catch (IllegalArgumentException | SecurityException e) {
            return R.forbidden(e.getMessage());
        } catch (Exception e) {
            return R.fail(e.getMessage());
        }
    }

    /** T6: 影片卡片 */
    @GetMapping("/manager/films/{filmId}/card")
    public R<Map<String, Object>> managerFilmCard(@PathVariable Long filmId) {
        try {
            return R.ok(bizViewService.managerFilmCard(filmId));
        } catch (IllegalArgumentException | SecurityException e) {
            return R.forbidden(e.getMessage());
        } catch (Exception e) {
            return R.fail(e.getMessage());
        }
    }

    @GetMapping("/manager/customers")
    public R<Map<String, Object>> managerCustomers(
            @RequestParam(required = false) Long deptId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        try {
            return R.ok(bizViewService.managerCustomers(deptId, page, size));
        } catch (IllegalArgumentException | SecurityException e) {
            return R.forbidden(e.getMessage());
        } catch (Exception e) {
            return R.fail(e.getMessage());
        }
    }

    // ==================== 角色组织瘦身（2026-12-17） ====================
    // 分析师分析台 / 市场选品台接口随角色删除；对比矩阵/分类排行并入经理经营台 managerOverview。

    private Long toLong(Object v) {
        if (v == null) return null;
        if (v instanceof Number n) return n.longValue();
        try {
            return Long.parseLong(v.toString());
        } catch (Exception e) {
            throw new IllegalArgumentException("参数格式错误: " + v);
        }
    }
}
