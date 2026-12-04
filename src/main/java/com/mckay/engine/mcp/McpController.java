package com.mckay.engine.mcp;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Post;
import jakarta.inject.Inject;

/**
 * 手写 JSON-RPC 2.0 MCP 端点（零新 pom 依赖，复用 netty server）：POST /mcp。
 * 分发：initialize / tools/list / tools/call；未知方法 → JSON-RPC 错误。
 * 认证：入口校验 Authorization: Bearer <mcp.token>（用 {@link McpAuthFilter}.authorized），
 * 未授权返回 401。不用 @ServerFilter（Micronaut 4 @RequestFilter 不接收 FilterChain 参数）。
 */
@Controller("/mcp")
public class McpController {
    private static final String PROTOCOL_VERSION = "2025-03-26";
    private static final String SERVER_NAME = "site-engine";
    private static final String SERVER_VERSION = "0.1.0";

    private final McpToolRegistry registry;
    private final ObjectMapper mapper;
    private final McpAuthFilter auth;

    // 便捷构造：默认 mapper（测试复用），无认证。
    public McpController(McpToolRegistry registry) {
        this(registry, new ObjectMapper(), new McpAuthFilter(false, ""));
    }

    // 便捷构造：显式 mapper（测试复用 process 逻辑），无认证。
    public McpController(McpToolRegistry registry, ObjectMapper mapper) {
        this(registry, mapper, new McpAuthFilter(false, ""));
    }

    @Inject
    public McpController(McpToolRegistry registry, ObjectMapper mapper, McpAuthFilter auth) {
        this.registry = registry;
        this.mapper = mapper;
        this.auth = auth;
    }

    /** POST /mcp → JSON-RPC 响应。未授权 → 401。 */
    @Post(produces = MediaType.APPLICATION_JSON)
    public HttpResponse<String> mcp(HttpRequest<?> request, @Body JsonNode body) {
        if (!auth.authorized(request)) {
            return HttpResponse.status(HttpStatus.UNAUTHORIZED, "Unauthorized");
        }
        try {
            return HttpResponse.ok(mapper.writeValueAsString(process(body)))
                .contentType(MediaType.APPLICATION_JSON);
        } catch (JsonProcessingException e) {
            return HttpResponse.serverError();
        }
    }

    /** 可测分发入口：body → JSON-RPC 响应 JsonNode。 */
    public JsonNode process(JsonNode body) {
        String id = text(body, "id");
        String method = text(body, "method");
        // 兼容 style：method 也可能在 params.method（部分调用方包装方式）。
        if (method == null && body.has("params") && body.get("params").isObject()) {
            method = text(body.get("params"), "method");
        }
        JsonNode params = body.has("params") && body.get("params").isObject()
            ? body.get("params") : mapper.createObjectNode();

        try {
            JsonNode result = dispatch(method, params);
            return success(id, result);
        } catch (McpToolException e) {
            return error(id, e.code(), e.getMessage());
        } catch (Exception e) {
            return error(id, -32603, "Internal error: " + e.getMessage());
        }
    }

    private JsonNode dispatch(String method, JsonNode params) {
        if (method == null) {
            throw new McpToolException(-32600, "Invalid request: method missing");
        }
        switch (method) {
            case "initialize":
                return initialize(params);
            case "tools/list":
                return toolsList(params);
            case "tools/call":
                return toolsCall(params);
            default:
                throw new McpToolException(-32601, "Method not found: " + method);
        }
    }

    /** initialize → protocolVersion + serverInfo。 */
    private JsonNode initialize(JsonNode params) {
        ObjectNode out = mapper.createObjectNode();
        out.put("protocolVersion", PROTOCOL_VERSION);
        out.set("capabilities", mapper.createObjectNode());
        ObjectNode serverInfo = out.putObject("serverInfo");
        serverInfo.put("name", SERVER_NAME);
        serverInfo.put("version", SERVER_VERSION);
        return out;
    }

    /** tools/list → 工具描述符数组。 */
    private JsonNode toolsList(JsonNode params) {
        ArrayNode tools = mapper.createArrayNode();
        for (McpTool tool : registry.all()) {
            ObjectNode t = tools.addObject();
            t.put("name", tool.name());
            t.put("description", tool.description());
            t.set("inputSchema", tool.inputSchema().deepCopy());
        }
        ObjectNode out = mapper.createObjectNode();
        out.set("tools", tools);
        return out;
    }

    /** tools/call → { content:[{type:"text",text}], structuredContent }。未知工具 → JSON-RPC 错误。 */
    private JsonNode toolsCall(JsonNode params) {
        String name = text(params, "name");
        McpTool tool = (name == null) ? null : registry.get(name);
        if (tool == null) {
            throw new McpToolException(-32602, "Unknown tool: " + name);
        }
        JsonNode args = params.has("arguments") ? params.get("arguments") : mapper.createObjectNode();
        JsonNode structured;
        try {
            structured = tool.call(args);
        } catch (Exception e) {
            throw new McpToolException(-32603, "Tool call failed: " + e.getMessage());
        }
        ObjectNode contentItem = mapper.createObjectNode();
        contentItem.put("type", "text");
        contentItem.put("text", structured.toString());
        ArrayNode content = mapper.createArrayNode().add(contentItem);
        ObjectNode out = mapper.createObjectNode();
        out.set("content", content);
        out.set("structuredContent", structured);
        return out;
    }

    private JsonNode success(String id, JsonNode result) {
        ObjectNode out = mapper.createObjectNode();
        out.put("jsonrpc", "2.0");
        if (id != null) out.put("id", id);
        out.set("result", result);
        return out;
    }

    private JsonNode error(String id, int code, String message) {
        ObjectNode out = mapper.createObjectNode();
        out.put("jsonrpc", "2.0");
        if (id != null) out.put("id", id);
        ObjectNode err = out.putObject("error");
        err.put("code", code);
        err.put("message", message);
        return out;
    }

    private String text(JsonNode node, String field) {
        if (node == null || !node.has(field)) return null;
        JsonNode v = node.get(field);
        return v.isNull() ? null : v.asText();
    }
}