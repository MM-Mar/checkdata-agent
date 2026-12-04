package com.checkdata.agent.sys.controller;

import cn.dev33.satoken.annotation.SaCheckRole;
import com.checkdata.agent.common.R;
import com.checkdata.agent.common.audit.AuditLog;
import com.checkdata.agent.sys.dto.RoleFormDTO;
import com.checkdata.agent.sys.entity.SysRole;
import com.checkdata.agent.sys.service.RoleService;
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
 * 角色接口（CRUD + 状态切换，仅 admin 可访问）。
 */
@Slf4j
@RestController
@RequestMapping("/sys/role")
@RequiredArgsConstructor
@SaCheckRole("admin")
public class RoleController {

    private final RoleService roleService;

    /**
     * 角色列表（仅 ACTIVE，用于用户编辑时选择角色）。
     */
    @GetMapping("/list")
    public R<List<SysRole>> list() {
        return R.ok(roleService.list());
    }

    /**
     * 所有角色（含禁用，用于管理页）。
     */
    @GetMapping("/all")
    public R<List<SysRole>> listAll() {
        return R.ok(roleService.listAll());
    }

    @GetMapping("/{id}")
    public R<SysRole> get(@PathVariable Long id) {
        return R.ok(roleService.getById(id));
    }

    @AuditLog(module = "role", action = "create")
    @PostMapping
    public R<SysRole> create(@Valid @RequestBody RoleFormDTO form) {
        return R.ok("新增成功", roleService.create(form));
    }

    @AuditLog(module = "role", action = "update")
    @PutMapping("/{id}")
    public R<SysRole> update(@PathVariable Long id, @Valid @RequestBody RoleFormDTO form) {
        return R.ok("更新成功", roleService.update(id, form));
    }

    @AuditLog(module = "role", action = "delete")
    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Long id) {
        roleService.delete(id);
        return R.ok("删除成功", null);
    }

    @AuditLog(module = "role", action = "changeStatus")
    @PutMapping("/{id}/status")
    public R<Void> changeStatus(@PathVariable Long id, @RequestParam String status) {
        roleService.changeStatus(id, status);
        return R.ok();
    }
}