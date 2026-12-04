package com.checkdata.agent.sys.service;

import com.checkdata.agent.sys.dto.DeptFormDTO;
import com.checkdata.agent.sys.entity.SysDept;
import com.checkdata.agent.sys.mapper.SysDeptMapper;
import com.checkdata.agent.sys.mapper.SysUserDeptMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 部门服务（CRUD + 状态切换 + 树查询）。
 * <p>
 * 树形构建：查所有 ACTIVE 部门，按 parent_id 分组，递归填充 children 字段。
 * 返回顶级部门（parent_id = 0）的列表。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DeptService {

    private static final String STATUS_ACTIVE = "ACTIVE";
    private static final String STATUS_DISABLED = "DISABLED";
    private static final long ROOT_PARENT_ID = 0L;

    private final SysDeptMapper sysDeptMapper;
    private final SysUserDeptMapper sysUserDeptMapper;
    private final DeptTreeCache deptTreeCache;

    /**
     * 构建完整的部门树（仅 ACTIVE）。
     */
    public List<SysDept> tree() {
        List<SysDept> all = sysDeptMapper.selectList(
                new LambdaQueryWrapper<SysDept>()
                        .eq(SysDept::getStatus, STATUS_ACTIVE)
                        .orderByAsc(SysDept::getSort));

        return buildTree(all);
    }

    /**
     * 构建完整的部门树（含所有状态，用于管理页）。
     */
    public List<SysDept> treeAll() {
        List<SysDept> all = sysDeptMapper.selectList(
                new LambdaQueryWrapper<SysDept>()
                        .orderByAsc(SysDept::getSort));

        return buildTree(all);
    }

    private List<SysDept> buildTree(List<SysDept> all) {
        if (all.isEmpty()) {
            return new ArrayList<>();
        }
        java.util.Map<Long, List<SysDept>> byParent = all.stream()
                .collect(java.util.stream.Collectors.groupingBy(SysDept::getParentId));
        for (SysDept dept : all) {
            dept.setChildren(byParent.getOrDefault(dept.getId(), new ArrayList<>()));
        }
        return byParent.getOrDefault(ROOT_PARENT_ID, new ArrayList<>());
    }

    public SysDept getById(Long id) {
        SysDept dept = sysDeptMapper.selectById(id);
        if (dept == null) {
            throw new IllegalArgumentException("部门不存在：" + id);
        }
        return dept;
    }

    @Transactional
    public SysDept create(DeptFormDTO dto) {
        Long parentId = dto.getParentId() != null ? dto.getParentId() : ROOT_PARENT_ID;

        String ancestors;
        if (parentId == ROOT_PARENT_ID) {
            ancestors = String.valueOf(ROOT_PARENT_ID);
        } else {
            SysDept parent = sysDeptMapper.selectById(parentId);
            if (parent == null) {
                throw new IllegalArgumentException("父部门不存在：" + parentId);
            }
            ancestors = parent.getAncestors() + "," + parentId;
        }

        SysDept dept = new SysDept();
        dept.setName(dto.getName());
        dept.setParentId(parentId);
        dept.setAncestors(ancestors);
        dept.setSort(dto.getSort() != null ? dto.getSort() : 0);
        dept.setStatus(dto.getStatus() != null ? dto.getStatus() : STATUS_ACTIVE);
        dept.setCreatedAt(LocalDateTime.now());
        dept.setUpdatedAt(LocalDateTime.now());
        sysDeptMapper.insert(dept);

        deptTreeCache.reload();
        log.info("[DeptService] 新增部门：{} (parent={})", dept.getName(), parentId);
        return dept;
    }

    @Transactional
    public SysDept update(Long id, DeptFormDTO dto) {
        SysDept dept = getById(id);

        Long newParentId = dto.getParentId() != null ? dto.getParentId() : ROOT_PARENT_ID;
        boolean parentChanged = !newParentId.equals(dept.getParentId());

        if (parentChanged) {
            if (newParentId.equals(id)) {
                throw new IllegalArgumentException("不能把自己设为父部门");
            }
            if (newParentId != ROOT_PARENT_ID) {
                SysDept newParent = sysDeptMapper.selectById(newParentId);
                if (newParent == null) {
                    throw new IllegalArgumentException("父部门不存在：" + newParentId);
                }
                if (newParent.getAncestors().contains("," + id + ",")
                        || newParent.getId().equals(id)) {
                    throw new IllegalArgumentException("不能把部门移到自己的子孙下面");
                }
            }

            String oldAncestors = dept.getAncestors();
            String newAncestors;
            if (newParentId == ROOT_PARENT_ID) {
                newAncestors = String.valueOf(ROOT_PARENT_ID);
            } else {
                SysDept parent = sysDeptMapper.selectById(newParentId);
                newAncestors = parent.getAncestors() + "," + newParentId;
            }
            dept.setAncestors(newAncestors);

            List<SysDept> descendants = sysDeptMapper.selectList(
                    new LambdaQueryWrapper<SysDept>()
                            .likeRight(SysDept::getAncestors, oldAncestors + "," + id));
            for (SysDept child : descendants) {
                child.setAncestors(newAncestors + "," + id + child.getAncestors().substring(oldAncestors.length()));
                child.setUpdatedAt(LocalDateTime.now());
                sysDeptMapper.updateById(child);
            }
        }

        dept.setName(dto.getName());
        dept.setParentId(newParentId);
        dept.setSort(dto.getSort() != null ? dto.getSort() : 0);
        dept.setStatus(dto.getStatus() != null ? dto.getStatus() : dept.getStatus());
        dept.setUpdatedAt(LocalDateTime.now());
        sysDeptMapper.updateById(dept);

        deptTreeCache.reload();
        log.info("[DeptService] 更新部门：{} (parent={})", dept.getName(), newParentId);
        return dept;
    }

    @Transactional
    public void delete(Long id) {
        SysDept dept = getById(id);

        Long childCount = sysDeptMapper.selectCount(
                new LambdaQueryWrapper<SysDept>().eq(SysDept::getParentId, id));
        if (childCount != null && childCount > 0) {
            throw new IllegalStateException("部门下还有 " + childCount + " 个子部门，无法删除");
        }

        Long userCount = sysUserDeptMapper.selectCount(
                new LambdaQueryWrapper<com.checkdata.agent.sys.entity.SysUserDept>()
                        .eq(com.checkdata.agent.sys.entity.SysUserDept::getDeptId, id));
        if (userCount != null && userCount > 0) {
            throw new IllegalStateException("部门下还有 " + userCount + " 个用户，无法删除");
        }

        sysDeptMapper.deleteById(id);
        deptTreeCache.reload();
        log.info("[DeptService] 删除部门：{}", dept.getName());
    }

    public void changeStatus(Long id, String status) {
        if (!STATUS_ACTIVE.equals(status) && !STATUS_DISABLED.equals(status)) {
            throw new IllegalArgumentException("无效状态：" + status);
        }
        SysDept dept = getById(id);
        dept.setStatus(status);
        dept.setUpdatedAt(LocalDateTime.now());
        sysDeptMapper.updateById(dept);

        deptTreeCache.reload();
        log.info("[DeptService] 部门状态变更：{} → {}", dept.getName(), status);
    }
}