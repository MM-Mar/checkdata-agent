package com.checkdata.agent.sys.service;

import com.checkdata.agent.sys.dto.RoleFormDTO;
import com.checkdata.agent.sys.entity.SysRole;
import com.checkdata.agent.sys.mapper.SysRoleMapper;
import com.checkdata.agent.sys.mapper.SysUserRoleMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 角色服务（CRUD + 状态切换）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RoleService {

    private static final String STATUS_ACTIVE = "ACTIVE";
    private static final String STATUS_DISABLED = "DISABLED";

    private final SysRoleMapper sysRoleMapper;
    private final SysUserRoleMapper sysUserRoleMapper;

    /**
     * 查询所有启用状态的角色（用于用户编辑时选择角色）。
     */
    public List<SysRole> list() {
        return sysRoleMapper.selectList(
                new LambdaQueryWrapper<SysRole>()
                        .eq(SysRole::getStatus, STATUS_ACTIVE)
                        .orderByAsc(SysRole::getSort));
    }

    /**
     * 查询所有角色（含禁用，用于管理页列表）。
     */
    public List<SysRole> listAll() {
        return sysRoleMapper.selectList(
                new LambdaQueryWrapper<SysRole>()
                        .orderByAsc(SysRole::getSort));
    }

    public SysRole getById(Long id) {
        SysRole role = sysRoleMapper.selectById(id);
        if (role == null) {
            throw new IllegalArgumentException("角色不存在：" + id);
        }
        return role;
    }

    public SysRole create(RoleFormDTO dto) {
        Long exist = sysRoleMapper.selectCount(
                new LambdaQueryWrapper<SysRole>().eq(SysRole::getCode, dto.getCode()));
        if (exist != null && exist > 0) {
            throw new IllegalArgumentException("角色代码已存在：" + dto.getCode());
        }

        SysRole role = new SysRole();
        role.setCode(dto.getCode());
        role.setName(dto.getName());
        role.setDataScope(dto.getDataScope());
        role.setSort(dto.getSort() != null ? dto.getSort() : 0);
        role.setStatus(dto.getStatus() != null ? dto.getStatus() : STATUS_ACTIVE);
        role.setCreatedAt(LocalDateTime.now());
        role.setUpdatedAt(LocalDateTime.now());
        sysRoleMapper.insert(role);

        log.info("[RoleService] 新增角色：{} ({})", role.getName(), role.getCode());
        return role;
    }

    public SysRole update(Long id, RoleFormDTO dto) {
        SysRole role = getById(id);

        if (!role.getCode().equals(dto.getCode())) {
            Long exist = sysRoleMapper.selectCount(
                    new LambdaQueryWrapper<SysRole>()
                            .eq(SysRole::getCode, dto.getCode())
                            .ne(SysRole::getId, id));
            if (exist != null && exist > 0) {
                throw new IllegalArgumentException("角色代码已存在：" + dto.getCode());
            }
        }

        role.setCode(dto.getCode());
        role.setName(dto.getName());
        role.setDataScope(dto.getDataScope());
        role.setSort(dto.getSort() != null ? dto.getSort() : 0);
        role.setStatus(dto.getStatus() != null ? dto.getStatus() : role.getStatus());
        role.setUpdatedAt(LocalDateTime.now());
        sysRoleMapper.updateById(role);

        log.info("[RoleService] 更新角色：{} ({})", role.getName(), role.getCode());
        return role;
    }

    public void delete(Long id) {
        SysRole role = getById(id);

        Long refCount = sysUserRoleMapper.selectCount(
                new LambdaQueryWrapper<com.checkdata.agent.sys.entity.SysUserRole>()
                        .eq(com.checkdata.agent.sys.entity.SysUserRole::getRoleId, id));
        if (refCount != null && refCount > 0) {
            throw new IllegalStateException("角色下还有 " + refCount + " 个用户，无法删除");
        }

        sysRoleMapper.deleteById(id);
        log.info("[RoleService] 删除角色：{} ({})", role.getName(), role.getCode());
    }

    public void changeStatus(Long id, String status) {
        if (!STATUS_ACTIVE.equals(status) && !STATUS_DISABLED.equals(status)) {
            throw new IllegalArgumentException("无效状态：" + status);
        }
        SysRole role = getById(id);
        role.setStatus(status);
        role.setUpdatedAt(LocalDateTime.now());
        sysRoleMapper.updateById(role);
        log.info("[RoleService] 角色状态变更：{} → {}", role.getCode(), status);
    }
}