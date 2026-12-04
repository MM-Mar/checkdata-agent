package com.checkdata.agent.sys.service;

import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.checkdata.agent.sys.dto.AuditQueryDTO;
import com.checkdata.agent.sys.entity.SysAuditLog;
import com.checkdata.agent.sys.mapper.SysAuditLogMapper;
import com.checkdata.agent.sys.vo.AuditLogVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class SysAuditLogService {

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final SysAuditLogMapper sysAuditLogMapper;

    public Page<AuditLogVO> pageQuery(AuditQueryDTO query) {
        Page<SysAuditLog> page = new Page<>(query.getPage(), query.getSize());
        LambdaQueryWrapper<SysAuditLog> wrapper = buildWrapper(query);
        wrapper.orderByDesc(SysAuditLog::getCreatedAt);

        Page<SysAuditLog> result = sysAuditLogMapper.selectPage(page, wrapper);

        Page<AuditLogVO> voPage = new Page<>(result.getCurrent(), result.getSize(), result.getTotal());
        voPage.setRecords(toVOList(result.getRecords()));
        return voPage;
    }

    public AuditLogVO getById(Long id) {
        SysAuditLog log = sysAuditLogMapper.selectById(id);
        if (log == null) return null;
        return toVO(log);
    }

    public List<AuditLogVO> listForExport(AuditQueryDTO query) {
        LambdaQueryWrapper<SysAuditLog> wrapper = buildWrapper(query);
        wrapper.orderByDesc(SysAuditLog::getCreatedAt);
        wrapper.last("LIMIT 10000");
        return toVOList(sysAuditLogMapper.selectList(wrapper));
    }

    private LambdaQueryWrapper<SysAuditLog> buildWrapper(AuditQueryDTO query) {
        LambdaQueryWrapper<SysAuditLog> w = new LambdaQueryWrapper<>();

        boolean isAdmin = StpUtil.hasRole("admin");
        if (!isAdmin) {
            Object loginId = StpUtil.getLoginId();
            if (loginId != null) {
                w.eq(SysAuditLog::getOperatorId, Long.valueOf(loginId.toString()));
            }
        }

        if (StringUtils.hasText(query.getModule())) {
            w.like(SysAuditLog::getModule, query.getModule());
        }
        if (StringUtils.hasText(query.getAction())) {
            w.eq(SysAuditLog::getAction, query.getAction());
        }
        if (StringUtils.hasText(query.getOperatorUsername())) {
            w.like(SysAuditLog::getOperatorUsername, query.getOperatorUsername());
        }
        if (query.getSuccess() != null) {
            w.eq(SysAuditLog::getSuccess, query.getSuccess());
        }
        if (StringUtils.hasText(query.getStartTime())) {
            try {
                LocalDateTime start = LocalDateTime.parse(query.getStartTime(), FMT);
                w.ge(SysAuditLog::getCreatedAt, start);
            } catch (Exception e) {
                log.warn("startTime parse fail: {}", query.getStartTime());
            }
        }
        if (StringUtils.hasText(query.getEndTime())) {
            try {
                LocalDateTime end = LocalDateTime.parse(query.getEndTime(), FMT);
                w.le(SysAuditLog::getCreatedAt, end);
            } catch (Exception e) {
                log.warn("endTime parse fail: {}", query.getEndTime());
            }
        }
        return w;
    }

    private List<AuditLogVO> toVOList(List<SysAuditLog> records) {
        if (records == null) return List.of();
        return records.stream().map(this::toVO).collect(Collectors.toList());
    }

    private AuditLogVO toVO(SysAuditLog entity) {
        AuditLogVO vo = new AuditLogVO();
        BeanUtils.copyProperties(entity, vo);
        return vo;
    }
}