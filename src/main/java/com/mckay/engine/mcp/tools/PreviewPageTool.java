package com.mckay.engine.mcp.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mckay.engine.datasource.DataSourceOverride;
import com.mckay.engine.mcp.McpTool;
import com.mckay.engine.service.PageRenderer;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import java.util.HashMap;
import java.util.Map;

/**
 * site_preview_page：渲染页面（fresh，跳过缓存），供 MCP 预览。
 * 输入 { locale, slug, site?, itemSlug?, queryParams?, dataSourceOverrides?, contextObject? }；
 * 输出 { html, missing }。dataSourceOverrides/contextObject 为 §6.4 可选覆盖（DataSource 编辑预览）。
 */
@Singleton
public class PreviewPageTool implements McpTool {
    private final ObjectMapper mapper = new ObjectMapper();
    private final PageRenderer renderer;

    @Inject
    public PreviewPageTool(PageRenderer renderer) {
        this.renderer = renderer;
    }

    @Override public String name() { return "site_preview_page"; }

    @Override public String description() {
        return "渲染页面预览（fresh 不读缓存）。missing=true 表示页面不存在。";
    }

    @Override public JsonNode inputSchema() {
        ObjectNode schema = mapper.createObjectNode();
        schema.put("type", "object");
        ObjectNode props = schema.putObject("properties");
        props.putObject("locale").put("type", "string");
        props.putObject("slug").put("type", "string");
        props.putObject("site").put("type", "string");
        props.putObject("itemSlug").put("type", "string");
        props.set("queryParams", mapper.createObjectNode().put("type", "object"));
        props.set("dataSourceOverrides", mapper.createObjectNode().put("type", "object"));
        props.set("contextObject", mapper.createObjectNode().put("type", "object"));
        return schema;
    }

    @Override public JsonNode call(JsonNode args) {
        String locale = text(args, "locale");
        String slug = text(args, "slug");
        String site = text(args, "site");
        String itemSlug = text(args, "itemSlug");
        Map<String, String> queryParams = new HashMap<>();
        JsonNode qp = args.path("queryParams");
        if (qp.isObject()) {
            qp.fields().forEachRemaining(e -> queryParams.put(e.getKey(), e.getValue().asText()));
        }
        Map<String, Object> overrides = parseOverrides(args.path("dataSourceOverrides"));
        Map<String, Object> contextObject = mapper.convertValue(args.path("contextObject"), Map.class);
        if (contextObject == null) contextObject = Map.of();

        String html = renderer.renderPreview(locale, slug, queryParams, site, itemSlug, overrides, contextObject);
        ObjectNode out = mapper.createObjectNode();
        if (html == null) {
            out.put("missing", true);
        } else {
            out.put("html", html);
            out.put("missing", false);
        }
        return out;
    }

    private String text(JsonNode node, String field) {
        if (node == null || !node.has(field)) return null;
        JsonNode v = node.get(field);
        return v.isNull() ? null : v.asText();
    }

    /** 解析 §6.4 dataSourceOverrides：{ symbol: { mode, value?, documentId?, limit? } } → 按 symbol 映射覆盖。 */
    private Map<String, Object> parseOverrides(JsonNode node) {
        Map<String, Object> out = new HashMap<>();
        if (node != null && node.isObject()) {
            node.fields().forEachRemaining(e -> {
                JsonNode v = e.getValue();
                if (v == null || v.isNull()) return;
                @SuppressWarnings("unchecked")
                Map<String, Object> map = mapper.convertValue(v, Map.class);
                out.put(e.getKey(), DataSourceOverride.fromMap(map));
            });
        }
        return out;
    }
}