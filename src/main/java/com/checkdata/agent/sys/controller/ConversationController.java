package com.checkdata.agent.sys.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.checkdata.agent.common.R;
import com.checkdata.agent.sys.dto.ConversationQueryDTO;
import com.checkdata.agent.sys.service.ConversationLogService;
import com.checkdata.agent.sys.vo.ConversationLogVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;

@Slf4j
@RestController
@RequestMapping("/conversations")
@RequiredArgsConstructor
public class ConversationController {

    private final ConversationLogService conversationLogService;

    @GetMapping("/page")
    public R<Map<String, Object>> page(@Valid ConversationQueryDTO query) {
        Page<ConversationLogVO> page = conversationLogService.pageQuery(query);
        Map<String, Object> data = new HashMap<>();
        data.put("records", page.getRecords());
        data.put("total", page.getTotal());
        data.put("page", page.getCurrent());
        data.put("size", page.getSize());
        return R.ok(data);
    }

    @GetMapping("/{id}")
    public R<ConversationLogVO> detail(@PathVariable Long id) {
        ConversationLogVO vo = conversationLogService.getById(id);
        if (vo == null) {
            return R.notFound("对话记录不存在");
        }
        return R.ok(vo);
    }
}