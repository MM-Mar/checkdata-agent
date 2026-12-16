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
 * 员工工作台：开单/归还/待办/我的客户/业绩（本分支）；经理/分析师/市场视图后续分支接入。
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
            @RequestParam(defaultValue = "20") int limit) {
        try {
            return R.ok(bizViewService.managerOrders(deptId, limit));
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

    // ==================== 分析师分析台 ====================

    @GetMapping("/analyst/compare")
    public R<Map<String, Object>> analystCompare() {
        try {
            return R.ok(bizViewService.analystCompare());
        } catch (IllegalArgumentException | SecurityException e) {
            return R.forbidden(e.getMessage());
        } catch (Exception e) {
            return R.fail(e.getMessage());
        }
    }

    @GetMapping("/analyst/categories")
    public R<Map<String, Object>> analystCategories() {
        try {
            return R.ok(bizViewService.analystCategories());
        } catch (IllegalArgumentException | SecurityException e) {
            return R.forbidden(e.getMessage());
        } catch (Exception e) {
            return R.fail(e.getMessage());
        }
    }

    @GetMapping("/analyst/pricebands")
    public R<Map<String, Object>> analystPriceBands() {
        try {
            return R.ok(bizViewService.analystPriceBands());
        } catch (IllegalArgumentException | SecurityException e) {
            return R.forbidden(e.getMessage());
        } catch (Exception e) {
            return R.fail(e.getMessage());
        }
    }

    // ==================== 市场选品台 ====================

    @GetMapping("/market/hot")
    public R<Map<String, Object>> marketHot(@RequestParam(defaultValue = "20") int limit) {
        try {
            return R.ok(bizViewService.marketHot(limit));
        } catch (IllegalArgumentException | SecurityException e) {
            return R.forbidden(e.getMessage());
        } catch (Exception e) {
            return R.fail(e.getMessage());
        }
    }

    @GetMapping("/market/stock")
    public R<Map<String, Object>> marketStock(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        try {
            return R.ok(bizViewService.marketStock(page, size));
        } catch (IllegalArgumentException | SecurityException e) {
            return R.forbidden(e.getMessage());
        } catch (Exception e) {
            return R.fail(e.getMessage());
        }
    }

    @GetMapping("/market/era")
    public R<Map<String, Object>> marketEra() {
        try {
            return R.ok(bizViewService.marketEra());
        } catch (IllegalArgumentException | SecurityException e) {
            return R.forbidden(e.getMessage());
        } catch (Exception e) {
            return R.fail(e.getMessage());
        }
    }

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
