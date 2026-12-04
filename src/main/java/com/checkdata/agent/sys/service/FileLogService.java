package com.checkdata.agent.sys.service;

import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.checkdata.agent.domain.entities.CheckdataConversation;
import com.checkdata.agent.domain.entities.CheckdataFile;
import com.checkdata.agent.mapper.CheckdataConversationMapper;
import com.checkdata.agent.mapper.CheckdataFileMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class FileLogService {

    private final CheckdataFileMapper fileMapper;
    private final CheckdataConversationMapper conversationMapper;

    public Page<CheckdataFile> pageQuery(int page, int size) {
        Page<CheckdataFile> p = new Page<>(Math.max(1, page), Math.min(100, size));
        LambdaQueryWrapper<CheckdataFile> wrapper = new LambdaQueryWrapper<>();

        boolean isAdmin = StpUtil.hasRole("admin");
        if (!isAdmin) {
            Object loginId = StpUtil.getLoginId();
            if (loginId != null) {
                List<String> convIds = conversationMapper.selectList(
                                new LambdaQueryWrapper<CheckdataConversation>()
                                        .eq(CheckdataConversation::getUserId, loginId.toString())
                                        .select(CheckdataConversation::getConversationId))
                        .stream()
                        .map(CheckdataConversation::getConversationId)
                        .distinct()
                        .collect(Collectors.toList());
                if (convIds.isEmpty()) {
                    wrapper.eq(CheckdataFile::getId, -1L);
                } else {
                    wrapper.in(CheckdataFile::getConversationId, convIds);
                }
            }
        }

        wrapper.orderByDesc(CheckdataFile::getCreatedAt);
        return fileMapper.selectPage(p, wrapper);
    }
}