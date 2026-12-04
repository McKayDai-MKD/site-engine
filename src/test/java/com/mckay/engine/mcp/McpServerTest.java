package com.mckay.engine.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.micronaut.context.annotation.Factory;
import io.micronaut.context.annotation.Bean;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.client.HttpClient;
import io.micronaut.runtime.server.EmbeddedServer;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * MCP 真实 HTTP 集成测试：POST /mcp（JSON-RPC 2.0）。
 * mcp.enabled=true + mcp.token=secret（application-test.properties）。带正确 token → 200；无 token → 401。
 * 用 @Factory 提供一个 echo McpTool bean 供 McpToolRegistry 收集（否则 registry 空）。
 */
@MicronautTest(transactional = false)
class McpServerTest {

    /** 测试用 echo 工具，注册为 McpTool bean 供 McpToolRegistry 收集。 */
    @Factory
    static class TestTools {
        @Bean
        @Singleton
        McpTool echoTool() {
            return new McpTool() {
                @Override public String name() { return "echo"; }
                @Override public String description() { return "echos the value arg"; }
                @Override public JsonNode inputSchema() {
                    ObjectNode s = new ObjectMapper().createObjectNode();
                    s.put("type", "object");
                    return s;
                }
                @Override public JsonNode call(JsonNode args) {
                    ObjectNode out = new ObjectMapper().createObjectNode();
                    out.put("echo", args.path("value").asText());
                    return out;
                }
            };
        }
    }

    @Inject
    EmbeddedServer server;

    private HttpClient client() {
        return HttpClient.create(server.getURL());
    }

    @Test
    void mcpEndpointReturnsToolsListWithAuth() {
        try (HttpClient c = client()) {
            HttpResponse<String> resp = c.toBlocking().exchange(
                HttpRequest.POST("/mcp", "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\",\"params\":{}}")
                    .header("Authorization", "Bearer secret")
                    .header("Content-Type", "application/json"),
                String.class);
            assertEquals(200, resp.getStatus().getCode(), "带 token 应 200，实际: " + resp.getStatus());
            assertTrue(resp.getBody().isPresent());
            assertTrue(resp.getBody().get().contains("tools"), "响应应含 tools，实际: " + resp.getBody().get());
        }
    }

    @Test
    void mcpEndpointRejectsMissingToken() {
        try (HttpClient c = client()) {
            // 无 token → 401。HttpClient.exchange 对非 2xx 抛 HttpClientResponseException，捕获断言状态码。
            io.micronaut.http.client.exceptions.HttpClientResponseException ex = assertThrows(
                io.micronaut.http.client.exceptions.HttpClientResponseException.class,
                () -> c.toBlocking().exchange(
                    HttpRequest.POST("/mcp", "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\",\"params\":{}}")
                        .header("Content-Type", "application/json"),
                    String.class));
            assertEquals(401, ex.getStatus().getCode(), "无 token 应 401，实际: " + ex.getStatus());
        }
    }
}