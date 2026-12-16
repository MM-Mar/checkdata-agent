package com.checkdata.agent.config.properties;

import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "data-agent")
public record DataAgentProperties(
        Safety safety,
        Schema schema,
        Chart chart,
        ExplainPrecheck explainPrecheck,
        @NotNull DataPermission dataPermission,
        SensitiveFilter sensitiveFilter
) {
    public record DataPermission(
            boolean enabled
    ) {}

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