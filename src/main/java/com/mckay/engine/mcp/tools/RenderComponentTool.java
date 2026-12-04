package com.mckay.engine.mcp.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mckay.engine.mcp.McpTool;
import com.mckay.engine.model.UiComponent;
import com.mckay.engine.render.TemplateEngine;
import com.mckay.engine.service.StrapiDataService;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import java.util.HashMap;
import java.util.Map;

/**
 * site_render_component：用给定 variables 渲染单个组件模板（Liquid）。
 * 输入 { locale, componentId, variables? }；输出 { html } / { status:"error", error }。
 */
@Singleton
public class RenderComponentTool implements McpTool {
    private final ObjectMapper mapper = new ObjectMapper();
    private final StrapiDataService dataService;
    private final TemplateEngine templateEngine;

    @Inject
    public RenderComponentTool(StrapiDataService dataService, TemplateEngine templateEngine) {
        this.dataService = dataService;
        this.templateEngine = templateEngine;
    }

    @Override public String name() { return "site_render_component"; }

    @Override public String description() {
        return "以给定变量渲染单个组件（componentId → templateCode → Liquid render）。";
    }

    @Override public JsonNode inputSchema() {
        ObjectNode schema = mapper.createObjectNode();
        schema.put("type", "object");
        ObjectNode props = schema.putObject("properties");
        props.putObject("locale").put("type", "string");
        props.putObject("componentId").put("type", "string");
        props.set("variables", mapper.createObjectNode().put("type", "object"));
        return schema;
    }

    @Override public JsonNode call(JsonNode args) {
        ObjectNode out = mapper.createObjectNode();
        try {
            String locale = text(args, "locale");
            String componentId = text(args, "componentId");
            if (componentId == null || componentId.isEmpty()) {
                throw new IllegalArgumentException("componentId is required");
            }
            Map<String, UiComponent> components = dataService.getUiComponents(locale);
            UiComponent component = components.get(componentId);
            if (component == null) {
                throw new IllegalArgumentException("component not found: " + componentId);
            }
            Map<String, Object> variables = new HashMap<>();
            JsonNode vars = args.path("variables");
            if (vars.isObject()) {
                vars.fields().forEachRemaining(e -> variables.put(e.getKey(), scalar(e.getValue())));
            }
            String html = templateEngine.render(component.templateCode(), components, variables).html();
            out.put("html", html);
        } catch (Exception e) {
            out.put("status", "error");
            out.put("error", e.getMessage());
        }
        return out;
    }

    private Object scalar(JsonNode v) {
        if (v.isNull()) return null;
        if (v.isBoolean()) return v.asBoolean();
        if (v.isIntegralNumber()) return v.asLong();
        if (v.isNumber()) return v.asDouble();
        if (v.isTextual()) return v.asText();
        return v.toString();
    }

    private String text(JsonNode node, String field) {
        if (node == null || !node.has(field)) return null;
        JsonNode v = node.get(field);
        return v.isNull() ? null : v.asText();
    }
}