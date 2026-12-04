package com.checkdata.agent.sys.controller;

import cn.dev33.satoken.annotation.SaCheckRole;
import com.checkdata.agent.common.R;
import com.checkdata.agent.common.audit.AuditLog;
import com.checkdata.agent.sys.dto.DeptFormDTO;
import com.checkdata.agent.sys.entity.SysDept;
import com.checkdata.agent.sys.service.DeptService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 部门接口（CRUD + 状态切换 + 树查询，仅 admin 可访问）。
 */
@Slf4j
@RestController
@RequestMapping("/sys/dept")
@RequiredArgsConstructor
@SaCheckRole("admin")
public class DeptController {

    private final DeptService deptService;

    /**
     * 部门树（仅 ACTIVE，用于用户编辑时选择部门）。
     */
    @GetMapping("/tree")
    public R<List<SysDept>> tree() {
        return R.ok(deptService.tree());
    }

    /**
     * 完整部门树（含所有状态，用于管理页）。
     */
    @GetMapping("/tree-all")
    public R<List<SysDept>> treeAll() {
        return R.ok(deptService.treeAll());
    }

    @GetMapping("/{id}")
    public R<SysDept> get(@PathVariable Long id) {
        return R.ok(deptService.getById(id));
    }

    @AuditLog(module = "dept", action = "create")
    @PostMapping
    public R<SysDept> create(@Valid @RequestBody DeptFormDTO form) {
        return R.ok("新增成功", deptService.create(form));
    }

    @AuditLog(module = "dept", action = "update")
    @PutMapping("/{id}")
    public R<SysDept> update(@PathVariable Long id, @Valid @RequestBody DeptFormDTO form) {
        return R.ok("更新成功", deptService.update(id, form));
    }

    @AuditLog(module = "dept", action = "delete")
    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Long id) {
        deptService.delete(id);
        return R.ok("删除成功", null);
    }

    @AuditLog(module = "dept", action = "changeStatus")
    @PutMapping("/{id}/status")
    public R<Void> changeStatus(@PathVariable Long id, @RequestParam String status) {
        deptService.changeStatus(id, status);
        return R.ok();
    }
}