package com.checkdata.agent.sys.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("sys_audit_log")
public class SysAuditLog {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String module;

    private String action;

    private String targetId;

    @TableField("target_snapshot")
    private String targetSnapshot;

    @TableField("diff_json")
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