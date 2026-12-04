package com.checkdata.agent.config;

import com.checkdata.agent.config.properties.DataAgentProperties;
import com.checkdata.agent.config.properties.TavilyProperties;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

@Slf4j
@Configuration
public class CheckdataMcpConfig {

    @Bean(destroyMethod = "close")
    public McpSyncClient chartMcpSyncClient(DataAgentProperties props) {
        String mcpUrl = props.chart().mcpUrl();
        try {
            HttpClientStreamableHttpTransport transport =
                    HttpClientStreamableHttpTransport.builder(mcpUrl).build();
            McpSyncClient client = McpClient.sync(transport)
                    .requestTimeout(Duration.ofSeconds(300))
                    .build();
            client.initialize();
            log.info("[checkdata-agent] mcp-echarts 客户端初始化完成：{}", mcpUrl);
            return client;
        } catch (Exception e) {
            log.warn("[checkdata-agent] mcp-echarts 初始化失败，图表功能不可用：{}", e.getMessage());
            return null;
        }
    }

    @Bean(destroyMethod = "close", name = "tavilyMcpSyncClient")
    public McpSyncClient tavilyMcpSyncClient(TavilyProperties props) {
        String apiKey = props.apiKey();
        String mcpUrl = props.mcpUrl();
        if (apiKey == null || apiKey.isBlank()) {
            log.warn("[checkdata-agent] Tavily API key 未配置（tavily.api-key），联网功能不可用");
            return null;
        }
        try {
            HttpClientStreamableHttpTransport transport =
                    HttpClientStreamableHttpTransport.builder(mcpUrl)
                            .customizeRequest(rb -> rb.header("Authorization", "Bearer " + apiKey))
                            .build();
            McpSyncClient client = McpClient.sync(transport)
                    .requestTimeout(Duration.ofSeconds(300))
                    .build();
            client.initialize();
            log.info("[checkdata-agent] Tavily MCP 客户端初始化完成：{}", mcpUrl);
            return client;
        } catch (Exception e) {
            log.warn("[checkdata-agent] Tavily MCP 初始化失败，联网功能不可用：{}", e.getMessage());
            return null;
        }
    }
}