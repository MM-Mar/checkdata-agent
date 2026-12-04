package com.checkdata.agent.config.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "tavily")
public record TavilyProperties(
        String apiKey,
        String mcpUrl
) {}