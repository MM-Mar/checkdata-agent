package com.checkdata.agent.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Slf4j
@Component
public class ConversationUserIdBridge {

    private final JdbcTemplate jdbc;

    public ConversationUserIdBridge(@Qualifier("jdbcTemplate") JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void bridge(String conversationId, String userId) {
        if (conversationId == null || userId == null) {
            return;
        }
        try {
            int updated = jdbc.update(
                    "UPDATE agentx_conversation SET user_id = ? WHERE conversation_id = ? AND (user_id IS NULL OR user_id = '')",
                    userId, conversationId);
            if (updated > 0) {
                log.info("[conversation-bridge] 补写 userId: convId={}, userId={}, updated={}",
                        conversationId, userId, updated);
            }
        } catch (Exception e) {
            log.warn("[conversation-bridge] 补写 userId 失败: convId={}, userId={}, err={}",
                    conversationId, userId, e.getMessage());
        }
    }
}