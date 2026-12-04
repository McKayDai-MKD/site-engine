package com.mckay.engine.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mckay.engine.datasource.DataSource;
import com.mckay.engine.datasource.LegacyDataSourceParser;
import com.mckay.engine.datasource.QueryEncoding;
import com.mckay.engine.datasource.StrapiClient;
import com.mckay.engine.datasource.StructuredDataSourceParser;
import com.mckay.engine.model.Page;
import com.mckay.engine.model.UiComponent;
import com.mckay.engine.model.Variable;
import com.mckay.engine.section.Section;
import com.mckay.engine.section.SectionRegistry;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Strapi TEMPLATE§ 读取器（§5.3 renderRead 路径）：只读 page / ui-component。 */
@Singleton
public class StrapiDataService {
    private final StrapiClient client;
    private final SectionRegistry sections;
    private final ObjectMapper mapper;
    private final LegacyDataSourceParser legacyParser;
    /** 结构化 dataSource 显式 parser（忽略 Strapi 元数据 id/documentId/__component），无状态可复用。 */
    private final StructuredDataSourceParser structuredParser = new StructuredDataSourceParser();
    /** page 集合的 slug 字段名（site-strapi 小写 `slug`；legacy 大写 `Slug`）。查询 URL 用，非读取探测。 */
    private final String slugField;
    /** page 集合的 dataSources 组件字段名（site-strapi 小写 `dataSources`；legacy 大写 `DataSources`）。 */
    private final String datasourcesField;

    public StrapiDataService(StrapiClient client, SectionRegistry sections, ObjectMapper mapper) {
        this(client, sections, mapper, null, "slug", "dataSources");
    }

    /** 测试/配置便捷构造：带 legacy parser，字段名默认小写。 */
    public StrapiDataService(StrapiClient client, SectionRegistry sections, ObjectMapper mapper,
                             LegacyDataSourceParser legacyParser) {
        this(client, sections, mapper, legacyParser, "slug", "dataSources");
    }

    /** 测试/配置便捷构造：显式指定 page 集合字段名（兼容 legacy 大写驼峰命名），无 legacy parser。 */
    public StrapiDataService(StrapiClient client, SectionRegistry sections, ObjectMapper mapper,
                             String slugField, String datasourcesField) {
        this(client, sections, mapper, null, slugField, datasourcesField);
    }

    @Inject
    public StrapiDataService(StrapiClient client, SectionRegistry sections, ObjectMapper mapper,
                             LegacyDataSourceParser legacyParser,
                             @io.micronaut.context.annotation.Value("${cms.page-slug-field:slug}") String slugField,
                             @io.micronaut.context.annotation.Value("${cms.page-datasources-field:dataSources}") String datasourcesField) {
        this.client = client;
        this.sections = sections;
        this.mapper = mapper;
        this.legacyParser = legacyParser;
        this.slugField = slugField;
        this.datasourcesField = datasourcesField;
    }

    /** 门控：只允许 TEMPLATE§ 集合被此服务读取。 */
    public void assertTemplateSection(String collectionName) {
        if (!sections.is(collectionName, Section.TEMPLATE)) {
            throw new IllegalArgumentException("StrapiDataService reads TEMPLATE only, got: " + collectionName);
        }
    }

    public Page getPage(String locale, String slug) {
        assertTemplateSection("page");
        String query = "/api/pages?filters[" + slugField + "][$eq]=" + QueryEncoding.encode(slug) + "&locale=" + QueryEncoding.encode(locale)
            + "&populate[" + datasourcesField + "][populate]=*"; // 深层 populate 返回嵌套子组件（=true 不返回 fields/filters/sort/pagination，实测确认）
        JsonNode data = dataArray(client.get(query));
        if (data == null || data.isEmpty()) return null;
        JsonNode node = data.get(0);
        return new Page(
            text(node, "documentId"),
            textAny(node, "Slug", "slug"),
            textAny(node, "PageTemplateCode", "pageTemplateCode", "page_template_code"),
            parseDataSources(pathAny(node, "DataSources", "dataSources")),
            parseVariables(pathAny(node, "Variables", "variables")));
    }

    public Map<String, UiComponent> getUiComponents(String locale) {
        assertTemplateSection("ui-component");
        String query = "/api/ui-components?locale=" + QueryEncoding.encode(locale);
        JsonNode data = dataArray(client.get(query));
        Map<String, UiComponent> comps = new LinkedHashMap<>();
        if (data == null) return comps;
        for (JsonNode node : data) {
            String componentId = textAny(node, "ComponentID", "componentId");
            String templateCode = textAny(node, "TemplateCode", "templateCode");
            List<Variable> defaults = new ArrayList<>();
            JsonNode defs = pathAny(node, "DefaultVariables", "defaultVariables");
            if (defs != null && defs.isArray()) {
                for (JsonNode d : defs) {
                    defaults.add(new Variable(text(d, "propertyName"), text(d, "propertyValue")));
                }
            }
            comps.put(componentId, new UiComponent(componentId, templateCode, defaults));
        }
        return comps;
    }

    private JsonNode dataArray(String json) {
        try {
            JsonNode root = mapper.readTree(json);
            return root.path("data");
        } catch (Exception e) {
            throw new com.mckay.engine.datasource.StrapiQueryException("Failed to parse Strapi response", e);
        }
    }

    private List<DataSource> parseDataSources(JsonNode arr) {
        List<DataSource> list = new ArrayList<>();
        if (arr == null || !arr.isArray()) return list;
        for (JsonNode n : arr) {
            String type = textAny(n, "Type", "type");
            if ("MakeRandom".equalsIgnoreCase(type) && legacyParser != null) {
                // MakeRandom 数据源：无查询，生成随机数绑定到 symbol
                String symbol = textAny(n, "ReferenceIdentitySymbol", "reference_identity_symbol");
                list.add(DataSource.makeRandom(symbol));
            } else {
                JsonNode url = pathAny(n, "ApiMappingUrl", "api_mapping_url");
                if (url != null && !url.isNull() && legacyParser != null) {
                    DataSource ds = legacyParser.parse(url.asText());
                    // 回填 reference_identity_symbol（type 由 MakeRandom 分支 + parser 的 sourceType 处理）
                    String symbol = textAny(n, "ReferenceIdentitySymbol", "reference_identity_symbol");
                    // 回填 reference_identity_symbol_type：legacy 用 "SingleObject"（模板取 result.data[0]），
                    // 决定 executor 绑定原始 Strapi 响应对象 {data:[...]} 而非扁平 List。Example legacy 无此字段 → null。
                    String symbolType = textAny(n, "ReferenceIdentitySymbolType", "reference_identity_symbol_type");
                    ds = new DataSource(ds.sourceType(), ds.collectionName(), ds.fields(), ds.filters(), ds.sort(),
                        ds.pagination(), symbol, ds.currentObjectId(), ds.currentObjectIsSlug(),
                        ds.variableAssignments(), symbolType, ds.makeRandom());
                    list.add(ds);
                } else {
                    // 结构化路径：显式 parser（忽略 Strapi 元数据 id/documentId/__component）——C1-2 修复
                    list.add(structuredParser.parse(n));
                }
            }
        }
        return list;
    }

    private Map<String, Object> parseVariables(JsonNode obj) {
        Map<String, Object> vars = new LinkedHashMap<>();
        if (obj != null && obj.isObject()) {
            obj.fields().forEachRemaining(e -> vars.put(e.getKey(), toScalar(e.getValue())));
        }
        return vars;
    }

    private Object toScalar(JsonNode node) {
        if (node == null || node.isNull()) return null;
        if (node.isBoolean()) return node.asBoolean();
        // 不能写成 `isIntegralNumber() ? asLong() : asDouble()` —— 三元里 long/double 混合
        // 会被数值提升成 double，Long 变 3.0 Double。必须拆开让 asLong() 单独返回 Long。
        if (node.isIntegralNumber()) return node.asLong();
        if (node.isNumber()) return node.asDouble();
        if (node.isTextual()) return node.asText();
        return node.toString(); // 嵌套对象/数组 → 字符串兜底（本期不展开）
    }

    private String text(JsonNode node, String field) {
        JsonNode v = node.get(field);
        return v == null || v.isNull() ? null : v.asText();
    }

    /** 多候选字段名读取：legacy 用大写驼峰（Slug/PageTemplateCode/ComponentID/TemplateCode/ApiMappingUrl），
     *  新站可能用小写/下划线。按顺序探测第一个非 null 值。 */
    private String textAny(JsonNode node, String... candidates) {
        for (String field : candidates) {
            JsonNode v = node.get(field);
            if (v != null && !v.isNull()) return v.asText();
        }
        return null;
    }

    /** 多候选字段名读取对象节点：与 textAny 对称，返回第一个"存在且非 null"的节点。 */
    private JsonNode pathAny(JsonNode node, String... candidates) {
        for (String field : candidates) {
            JsonNode v = node.get(field);
            if (v != null && !v.isNull()) return v;
        }
        return null;
    }
}
