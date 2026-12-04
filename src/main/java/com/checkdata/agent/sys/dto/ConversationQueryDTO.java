package com.checkdata.agent.sys.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class ConversationQueryDTO {

    @Min(1)
    private Integer page = 1;

    @Min(1)
    @Max(100)
    private Integer size = 20;

    @Size(max = 64)
    private String conversationId;

    @Size(max = 32)
    private String userId;

    @Size(max = 32)
    private String status;

    @Size(max = 20)
    private String startTime;

    @Size(max = 20)
    private String endTime;
}