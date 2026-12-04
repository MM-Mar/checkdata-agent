package com.checkdata.agent.config.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "data-agent")
public record DataAgentProperties(
        Safety safety,
        Schema schema,
        Chart chart,
        ExplainPrecheck explainPrecheck,
        boolean dataPermission,
        SensitiveFilter sensitiveFilter
) {
    public record Safety(
            long maxRows,
            int maxJoins,
            int queryTimeoutSeconds
    ) {}

    public record Schema(
            String provider,
            Mschema mschema
    ) {}

    public record Mschema(
            String excludeTables,
            String refreshCron
    ) {}

    public record Chart(
            String mcpUrl,
            ChartMinio minio
    ) {}

    public record ChartMinio(
            String endpoint,
            int port,
            boolean useSsl
    ) {}

    public record ExplainPrecheck(
            int timeoutSeconds,
            long maxEstimatedRows
    ) {}

    public record SensitiveFilter(
            boolean enabled,
            String maskFields
    ) {}
}