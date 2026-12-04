package com.checkdata.agent.sys.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class AuditQueryDTO {

    @Min(1)
    private Integer page = 1;

    @Min(1)
    @Max(100)
    private Integer size = 20;

    @Size(max = 64)
    private String module;

    @Size(max = 32)
    private String action;

    @Size(max = 64)
    private String operatorUsername;

    private Boolean success;

    @Size(max = 20)
    private String startTime;

    @Size(max = 20)
    private String endTime;
}