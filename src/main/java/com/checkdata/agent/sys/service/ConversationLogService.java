package com.checkdata.agent.sys.service;

import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.checkdata.agent.sys.dto.ConversationQueryDTO;
import com.checkdata.agent.sys.vo.ConversationLogVO;
import com.checkdata.agent.domain.entities.CheckdataConversation;
import com.checkdata.agent.mapper.CheckdataConversationMapper;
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
public class ConversationLogService {

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final CheckdataConversationMapper conversationMapper;

    public Page<ConversationLogVO> pageQuery(ConversationQueryDTO query) {
        Page<CheckdataConversation> page = new Page<>(query.getPage(), query.getSize());
        LambdaQueryWrapper<CheckdataConversation> wrapper = buildWrapper(query);
        wrapper.orderByDesc(CheckdataConversation::getCreatedAt);

        Page<CheckdataConversation> result = conversationMapper.selectPage(page, wrapper);

        Page<ConversationLogVO> voPage = new Page<>(result.getCurrent(), result.getSize(), result.getTotal());
        voPage.setRecords(toVOList(result.getRecords()));
        return voPage;
    }

    public ConversationLogVO getById(Long id) {
        CheckdataConversation entity = conversationMapper.selectById(id);
        if (entity == null) return null;
        boolean isAdmin = StpUtil.hasRole("admin");
        if (!isAdmin) {
            Object loginId = StpUtil.getLoginId();
            if (loginId == null || !loginId.toString().equals(entity.getUserId())) {
                return null;
            }
        }
        return toVO(entity);
    }

    private LambdaQueryWrapper<CheckdataConversation> buildWrapper(ConversationQueryDTO query) {
        LambdaQueryWrapper<CheckdataConversation> w = new LambdaQueryWrapper<>();

        boolean isAdmin = StpUtil.hasRole("admin");
        if (!isAdmin) {
            Object loginId = StpUtil.getLoginId();
            if (loginId != null) {
                w.eq(CheckdataConversation::getUserId, loginId.toString());
            }
        } else if (StringUtils.hasText(query.getUserId())) {
            w.eq(CheckdataConversation::getUserId, query.getUserId());
        }

        if (StringUtils.hasText(query.getConversationId())) {
            w.like(CheckdataConversation::getConversationId, query.getConversationId());
        }
        if (StringUtils.hasText(query.getStatus())) {
            w.eq(CheckdataConversation::getStatus, query.getStatus());
        }
        if (StringUtils.hasText(query.getStartTime())) {
            try {
                LocalDateTime start = LocalDateTime.parse(query.getStartTime(), FMT);
                w.ge(CheckdataConversation::getCreatedAt, start);
            } catch (Exception e) {
                log.warn("startTime parse fail: {}", query.getStartTime());
            }
        }
        if (StringUtils.hasText(query.getEndTime())) {
            try {
                LocalDateTime end = LocalDateTime.parse(query.getEndTime(), FMT);
                w.le(CheckdataConversation::getCreatedAt, end);
            } catch (Exception e) {
                log.warn("endTime parse fail: {}", query.getEndTime());
            }
        }
        return w;
    }

    private List<ConversationLogVO> toVOList(List<CheckdataConversation> records) {
        if (records == null) return List.of();
        return records.stream().map(this::toVO).collect(Collectors.toList());
    }

    private ConversationLogVO toVO(CheckdataConversation entity) {
        ConversationLogVO vo = new ConversationLogVO();
        BeanUtils.copyProperties(entity, vo);
        return vo;
    }
}