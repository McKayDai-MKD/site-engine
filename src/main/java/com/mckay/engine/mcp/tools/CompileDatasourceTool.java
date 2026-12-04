package com.mckay.engine.mcp.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mckay.engine.datasource.DataSource;
import com.mckay.engine.datasource.StrapiQueryBuilder;
import com.mckay.engine.datasource.StructuredDataSourceParser;
import com.mckay.engine.mcp.McpTool;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;

/**
 * site_compile_datasource：把结构化 dataSource JSON 编译成 Strapi REST 查询 URL。
 * 输入 { datasource, locale?, site? }；输出 { status:"ok"|"error", queryUrl?, error? }。
 * 与 Strapi 插件 site_validate_datasource 的客户端侧编译对称（此处为引擎侧权威编译）。
 */
@Singleton
public class CompileDatasourceTool implements McpTool {
    private final ObjectMapper mapper = new ObjectMapper();
    private final StructuredDataSourceParser parser;
    private final StrapiQueryBuilder builder;

    @Inject
    public CompileDatasourceTool(StructuredDataSourceParser parser, StrapiQueryBuilder builder) {
        this.parser = parser;
        this.builder = builder;
    }

    @Override public String name() { return "site_compile_datasource"; }

    @Override public String description() {
        return "编译结构化数据源为 Strapi REST 查询 URL（四段门控之外的语法/集合校验）。";
    }

    @Override public JsonNode inputSchema() {
        ObjectNode schema = mapper.createObjectNode();
        schema.put("type", "object");
        ObjectNode props = schema.putObject("properties");
        props.set("datasource", mapper.createObjectNode().put("type", "object")
            .set("properties", mapper.createObjectNode()));
        props.putObject("locale").put("type", "string");
        props.putObject("site").put("type", "string");
        return schema;
    }

    @Override public JsonNode call(JsonNode args) {
        ObjectNode out = mapper.createObjectNode();
        try {
            JsonNode dsNode = args.path("datasource");
            if (dsNode == null || dsNode.isMissingNode() || dsNode.isNull()) {
                throw new IllegalArgumentException("datasource is required");
            }
            DataSource ds = parser.parse(dsNode);
            String locale = text(args, "locale");
            String site = text(args, "site");
            String queryUrl = builder.build(ds, locale, site);
            out.put("status", "ok");
            out.put("queryUrl", queryUrl);
        } catch (Exception e) {
            out.put("status", "error");
            out.put("error", e.getMessage());
        }
        return out;
    }

    private String text(JsonNode node, String field) {
        if (node == null || !node.has(field)) return null;
        JsonNode v = node.get(field);
        return v.isNull() ? null : v.asText();
    }
}