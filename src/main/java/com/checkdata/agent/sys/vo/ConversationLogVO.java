package com.checkdata.agent.sys.vo;

import lombok.Data;

import java.time.LocalDateTime;

@Data
public class ConversationLogVO {

    private Long id;

    private String conversationId;

    private String sessionId;

    private String userId;

    private String question;

    private String status;

    private LocalDateTime createdAt;

    private LocalDateTime completedAt;
}