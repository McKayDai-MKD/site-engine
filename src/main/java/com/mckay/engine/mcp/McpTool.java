package com.mckay.engine.mcp;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * MCP 渲染原语工具：name/description/inputSchema + call(args) → structured 结果。
 * call 返回的 JsonNode 即 structuredContent，控制器包装成 { content:[{type:"text",text}], structuredContent }。
 */
public interface McpTool {
    /** 工具名（MCP tools/call 的 name）。 */
    String name();

    /** 工具描述（tools/list 展示）。 */
    String description();

    /** 工具入参的 JSON Schema（tools/list 展示）。 */
    JsonNode inputSchema();

    /** 执行工具，返回 structured 结果 JsonNode。错误由具体工具编码到结果（如 {status:"error",error}）。 */
    JsonNode call(JsonNode args) throws Exception;
}