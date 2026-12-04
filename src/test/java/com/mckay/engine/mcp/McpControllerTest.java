package com.mckay.engine.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** MCP JSON-RPC 2.0 分发：initialize / tools/list / tools/call / 未知方法。 */
class McpControllerTest {
    private final ObjectMapper mapper = new ObjectMapper();

    /** 造一个注册了 echo 工具的 registry。 */
    private McpToolRegistry registryWith(McpTool tool) {
        return new McpToolRegistry(List.of(tool));
    }

    private McpTool echoTool() {
        return new McpTool() {
            @Override public String name() { return "echo"; }
            @Override public String description() { return "echos the value arg"; }
            @Override public JsonNode inputSchema() {
                ObjectNode schema = mapper.createObjectNode();
                schema.put("type", "object");
                return schema;
            }
            @Override public JsonNode call(JsonNode args) {
                ObjectNode out = mapper.createObjectNode();
                out.put("echo", args.path("value").asText());
                return out;
            }
        };
    }

    @Test void initializeReturnsProtocolAndServerInfo() {
        McpController ctrl = new McpController(registryWith(echoTool()), mapper);
        ObjectNode body = mapper.createObjectNode();
        body.put("jsonrpc", "2.0");
        body.put("id", 1);
        body.put("method", "initialize");
        body.set("params", mapper.createObjectNode()
            .put("protocolVersion", "2025-03-26")
            .set("clientInfo", mapper.createObjectNode().put("name", "test")));

        JsonNode resp = ctrl.process(body);
        assertEquals("2.0", resp.path("jsonrpc").asText());
        assertEquals(1, resp.path("id").asInt());
        JsonNode result = resp.path("result");
        assertEquals("2025-03-26", result.path("protocolVersion").asText());
        assertEquals("site-engine", result.path("serverInfo").path("name").asText());
        assertTrue(result.path("serverInfo").has("version"));
    }

    @Test void toolsListReturnsRegisteredToolDescriptors() {
        McpController ctrl = new McpController(registryWith(echoTool()), mapper);
        ObjectNode body = mapper.createObjectNode();
        body.put("id", 2);
        body.put("method", "tools/list");
        body.set("params", mapper.createObjectNode());

        JsonNode resp = ctrl.process(body);
        JsonNode tools = resp.path("result").path("tools");
        assertTrue(tools.isArray());
        assertEquals(1, tools.size());
        assertEquals("echo", tools.get(0).path("name").asText());
        assertEquals("echos the value arg", tools.get(0).path("description").asText());
        assertTrue(tools.get(0).has("inputSchema"));
    }

    @Test void toolsCallInvokesToolAndReturnsStructuredContent() {
        McpController ctrl = new McpController(registryWith(echoTool()), mapper);
        ObjectNode body = mapper.createObjectNode();
        body.put("id", 3);
        body.put("method", "tools/call");
        ObjectNode params = mapper.createObjectNode();
        params.put("name", "echo");
        params.set("arguments", mapper.createObjectNode().put("value", "hello"));
        body.set("params", params);

        JsonNode resp = ctrl.process(body);
        JsonNode result = resp.path("result");
        // content 块：type=text
        assertEquals("text", result.path("content").get(0).path("type").asText());
        assertTrue(result.path("content").get(0).path("text").asText().contains("hello"));
        // structuredContent
        assertEquals("hello", result.path("structuredContent").path("echo").asText());
    }

    @Test void toolsCallUnknownToolReturnsJsonRpcError() {
        McpController ctrl = new McpController(registryWith(echoTool()), mapper);
        ObjectNode body = mapper.createObjectNode();
        body.put("id", 4);
        body.put("method", "tools/call");
        ObjectNode params = mapper.createObjectNode();
        params.put("name", "nope");
        body.set("params", params);

        JsonNode resp = ctrl.process(body);
        assertEquals(-32602, resp.path("error").path("code").asInt());
        assertTrue(resp.path("error").path("message").asText().contains("nope"));
    }

    @Test void unknownMethodReturnsJsonRpcMethodNotFound() {
        McpController ctrl = new McpController(registryWith(echoTool()), mapper);
        ObjectNode body = mapper.createObjectNode();
        body.put("id", 5);
        body.put("method", "bogus/method");
        body.set("params", mapper.createObjectNode());

        JsonNode resp = ctrl.process(body);
        assertEquals(-32601, resp.path("error").path("code").asInt());
    }
}