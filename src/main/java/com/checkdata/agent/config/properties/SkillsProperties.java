package com.checkdata.agent.config.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "skills")
public record SkillsProperties(
        String directory
) {}