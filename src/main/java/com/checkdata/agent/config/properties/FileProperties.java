package com.checkdata.agent.config.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "file")
public record FileProperties(
        int maxCount,
        int maxSizeMb,
        int largeFileThreshold,
        int textMaxLength
) {}