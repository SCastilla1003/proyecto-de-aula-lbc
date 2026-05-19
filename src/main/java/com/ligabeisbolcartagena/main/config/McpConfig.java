package com.ligabeisbolcartagena.main.config;

import io.modelcontextprotocol.client.McpSyncClient;
import org.springframework.ai.mcp.SyncMcpToolCallbackProvider;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

import java.util.List;

/**
 * Bean ToolCallbackProvider para BeisBot + MCP MongoDB.
 */
@Configuration
public class McpConfig {

    @Bean
    @Primary
    @ConditionalOnMissingBean(name = "mcpToolCallbacks")
    public ToolCallbackProvider mcpToolCallbackProvider(ObjectProvider<List<McpSyncClient>> syncClients) {
        List<McpSyncClient> clients = syncClients.stream().flatMap(List::stream).toList();
        if (clients.isEmpty()) {
            return () -> new ToolCallback[0];
        }
        return new SyncMcpToolCallbackProvider(clients);
    }
}
