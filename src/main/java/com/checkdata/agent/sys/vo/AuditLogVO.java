package com.checkdata.agent.sys.vo;

import lombok.Data;

import java.time.LocalDateTime;

@Data
public class AuditLogVO {

    private Long id;

    private String module;

    private String action;

    private String targetId;

    private String targetSnapshot;

    private String diffJson;

    private Long operatorId;

    private String operatorUsername;

    private String clientIp;

    private String userAgent;

    private Boolean success;

    private String errorMsg;

    private Integer durationMs;

    private LocalDateTime createdAt;
}