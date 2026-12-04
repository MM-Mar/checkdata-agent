package com.checkdata.agent.config.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "embeddings.store")
public record EmbeddingsStoreProperties(
        String host,
        int port,
        String database,
        String user,
        String password
) {}