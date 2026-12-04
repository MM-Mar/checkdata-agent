package com.checkdata.agent.sys.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.checkdata.agent.common.R;
import com.checkdata.agent.sys.dto.AuditQueryDTO;
import com.checkdata.agent.sys.service.SysAuditLogService;
import com.checkdata.agent.sys.vo.AuditLogVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@RestController
@RequestMapping("/audit")
@RequiredArgsConstructor
public class AuditLogController {

    private final SysAuditLogService sysAuditLogService;

    @GetMapping("/page")
    public R<Map<String, Object>> page(@Valid AuditQueryDTO query) {
        Page<AuditLogVO> page = sysAuditLogService.pageQuery(query);
        Map<String, Object> data = new HashMap<>();
        data.put("records", page.getRecords());
        data.put("total", page.getTotal());
        data.put("page", page.getCurrent());
        data.put("size", page.getSize());
        return R.ok(data);
    }

    @GetMapping("/{id}")
    public R<AuditLogVO> detail(@PathVariable Long id) {
        AuditLogVO vo = sysAuditLogService.getById(id);
        if (vo == null) {
            return R.notFound("审计日志不存在");
        }
        return R.ok(vo);
    }

    @GetMapping("/export")
    public R<List<AuditLogVO>> export(@Valid AuditQueryDTO query) {
        query.setSize(10000);
        return R.ok(sysAuditLogService.listForExport(query));
    }
}