package com.checkdata.agent.config.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "multimodal")
public record MultimodalProperties(
        String model,
        double temperature,
        int timeoutSeconds
) {}