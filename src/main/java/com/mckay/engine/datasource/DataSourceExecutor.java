package com.mckay.engine.datasource;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mckay.engine.section.Section;
import com.mckay.engine.section.SectionRegistry;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/** 执行结构化 DataSource：section 门控(business§) → ValueSource 解析 → 编译 → 取数 → 解析成 Liquid 变量。 */
@Singleton
public class DataSourceExecutor {
    private static final Logger LOG = LoggerFactory.getLogger(DataSourceExecutor.class);
    private final CollectionRegistry registry;
    private final SectionRegistry sections;
    private final StrapiQueryBuilder builder;
    private final StrapiClient client;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public DataSourceExecutor(CollectionRegistry registry, SectionRegistry sections,
                              StrapiQueryBuilder builder, StrapiClient client) {
        this.registry = registry;
        this.sections = sections;
        this.builder = builder;
        this.client = client;
    }

    /**
     * 执行 DataSource，返回数据（Collection → List，SingleObject → Map，MAKE_RANDOM → Number）。
     *
     * 已知边界：
     * - 无 site 参数的重载委托给 site 版（site=null，等同不带 site 过滤）。
     * - MAKE_RANDOM 直接返回 [0,100] 随机数，不做查询、不走 business§ 门控。
     * - SINGLE_OBJECT 场景的 site 若无调用方显式传入会丢，届时需从 renderContext/queryParams 注入。
     * - $in 的 split(",") 不做 trim/空段过滤——v1 手写配置可接受。
     * - null 的 renderContext / queryParams 按空 Map 处理（与 LiquidProcessor 对称）。
     */
    public Object execute(DataSource ds, String locale, Map<String, Object> renderContext,
                          Map<String, String> queryParams) {
        return execute(ds, locale, null, renderContext, queryParams);
    }

    /** site 作用域版：把 site 传入 builder（builder 负责拼 site 维度过滤）。site 为 null 等同不带 site。 */
    public Object execute(DataSource ds, String locale, String site, Map<String, Object> renderContext,
                          Map<String, String> queryParams) {
        if (ds.sourceType() == SourceType.MAKE_RANDOM) {
            return randomValue(ds.makeRandom()); // 绑定到 referenceIdentitySymbol
        }
        if (!sections.is(ds.collectionName(), Section.BUSINESS)) {
            throw new IllegalArgumentException("DataSource can only reference business collections, got: "
                + ds.collectionName() + " (" + sections.sectionOf(ds.collectionName()) + ")");
        }
        Map<String, Object> ctx = renderContext == null ? Map.of() : renderContext;
        Map<String, String> qp = queryParams == null ? Map.of() : queryParams;
        // 内嵌变量赋值：先于自身 query 执行，把计算值绑定进 renderContext（ctx 是 PageRenderer 的可变
        // variables map → 后续数据源 filter / Liquid 可见）。fail-soft：不可解析的赋值跳过，不 fail 数据源。
        applyVariableAssignments(ds.variableAssignments(), ctx);
        List<QueryFilter> resolved = resolveFilters(ds.filters(), ctx, qp);
        QueryPagination resolvedPagination = resolvePagination(ds.pagination(), ctx, qp);
        // FromSlug：currentObjectId=${slug} 时从 renderContext["slug"] 解析详情页标识（URL 末段）。
        // 非 ${slug} 则用配置值。currentObjectIsSlug 透传决定 builder 按 slug filter 还是 id path 查。
        String currentObjectId = resolveCurrentObjectId(ds.currentObjectId(), ctx);
        DataSource resolvedDs = new DataSource(ds.sourceType(), ds.collectionName(), ds.fields(),
            resolved, ds.sort(), resolvedPagination, ds.referenceIdentitySymbol(), currentObjectId,
            ds.currentObjectIsSlug(), ds.variableAssignments(), ds.referenceIdentitySymbolType(), ds.makeRandom());
        String query = builder.build(resolvedDs, locale, site);
        String json = client.get(query);
        try {
            JsonNode root = objectMapper.readTree(json);
            JsonNode data = root.path("data");
            if (ds.sourceType() == SourceType.SINGLE_OBJECT) {
                // documentId 模式 data 是对象；slug 模式（filter 查询）data 是数组 → 取第一个。
                JsonNode single = data.isArray() && !data.isEmpty() ? data.get(0) : data;
                return objectMapper.convertValue(single, Map.class);
            }
            // legacy ReferenceIdentitySymbolType=SingleObject：Collection 数据源也绑定原始 Strapi 响应
            // 对象 {data:[...], meta:{...}}（模板取 result.data[0] / total.meta.pagination.total）。additive：
            // 无该 type（Example legacy / 结构化 Collection）保持绑定扁平 List（{% for x in symbol %}）。
            if ("SingleObject".equalsIgnoreCase(ds.referenceIdentitySymbolType())) {
                return objectMapper.convertValue(root, Map.class);
            }
            return objectMapper.convertValue(data, List.class);
        } catch (Exception e) {
            throw new StrapiQueryException("Failed to parse Strapi response for " + ds.collectionName(), e);
        }
    }

    private List<QueryFilter> resolveFilters(List<QueryFilter> filters, Map<String, Object> renderContext,
                                             Map<String, String> queryParams) {
        if (filters == null) return List.of();
        List<QueryFilter> resolved = new ArrayList<>();
        for (QueryFilter f : filters) {
            switch (f.valueSource()) {
                case LITERAL -> resolved.add(f);
                case FROM_VARIABLE -> {
                    Object value = resolveVariable(f.variableExpression(), renderContext);
                    // fail-closed：上下文缺该变量 → 跳过 filter（避免 $contains= 空值匹配全部行）。
                    if (value == null) continue;
                    resolved.add(new QueryFilter(f.field(), f.operator(), FilterValueSource.LITERAL,
                        String.valueOf(value), null, null));
                }
                case FROM_QUERY_STRING -> {
                    String value = queryParams.get(f.queryStringKey());
                    if (value == null) {
                        value = f.literalValue(); // ${var:default} 缺参 → 用默认值（fail-safe）
                    }
                    if (value == null) {
                        // renderContext 兜底：详情页 ${id}/${slug} 无 query 参数时，从 PageRenderer 注入的
                        // variables（id=itemSlug / slug=itemSlug）解析。legacy ApiMappingUrl 用 ${id}。
                        Object ctxVal = resolveVariable(f.queryStringKey(), renderContext);
                        if (ctxVal != null) value = String.valueOf(ctxVal);
                    }
                    if (value == null) continue; // 无默认且缺参 → fail-closed 跳过
                    resolved.add(new QueryFilter(f.field(), f.operator(), FilterValueSource.LITERAL,
                        value, null, null));
                }
            }
        }
        return resolved;
    }

    private QueryPagination resolvePagination(QueryPagination pg, Map<String, Object> renderContext,
                                              Map<String, String> queryParams) {
        if (pg == null) return null;
        Integer start = pg.start();
        Integer page = pg.page();
        if (pg.startExpression() != null) {
            Object v = resolveVariable(stripBraces(pg.startExpression()), renderContext);
            start = v == null ? null : ((Number) v).intValue();
        }
        if (pg.pageExpression() != null) {
            String expr = stripBraces(pg.pageExpression()); // page:1 → qs key "page", default "1"
            String qsKey = expr;
            String defaultVal = null;
            if (expr.contains(":")) {
                String[] ep = expr.split(":", 2);
                qsKey = ep[0];
                defaultVal = ep[1];
            }
            String qsVal = queryParams.get(qsKey);
            if (qsVal != null) {
                try {
                    page = Integer.parseInt(qsVal.trim());
                } catch (NumberFormatException e) {
                    LOG.warn("Non-numeric query param {} value '{}' ignored", qsKey, qsVal);
                    page = null; // fail-closed：跳过 page 覆盖
                }
            } else if (defaultVal != null) {
                try {
                    page = Integer.parseInt(defaultVal.trim());
                } catch (NumberFormatException e) {
                    LOG.warn("Non-numeric default for {} '{}' ignored", qsKey, defaultVal);
                    page = null;
                }
            }
        }
        return new QueryPagination(start, pg.limit(), page, pg.pageSize(), pg.withCount(), null, null);
    }

    /** 解析 SINGLE_OBJECT 的 currentObjectId：${slug} 从 renderContext["slug"] 取；否则原值。 */
    private String resolveCurrentObjectId(String currentObjectId, Map<String, Object> renderContext) {
        if (currentObjectId == null) return null;
        if ("${slug}".equals(currentObjectId)) {
            Object slug = renderContext.get("slug");
            return slug == null ? null : String.valueOf(slug);
        }
        return currentObjectId;
    }

    private String stripBraces(String expr) {
        if (expr != null && expr.startsWith("${") && expr.endsWith("}")) {
            return expr.substring(2, expr.length() - 1);
        }
        return expr;
    }

    /**
     * 执行内嵌变量赋值：把 valueExpression 计算结果绑定到 key，写入 renderContext。
     * - 含点分路径 → resolveVariable 穿透取变量值；不可解析 → warn + 跳过（fail-soft，不 fail 数据源）。
     * - 无点分 → 字面值：数字串转 Integer（供 pagination 等取数），否则原样 String。
     */
    private void applyVariableAssignments(List<VariableAssignment> assignments, Map<String, Object> ctx) {
        if (assignments == null) return;
        for (VariableAssignment va : assignments) {
            if (va.key() == null || va.valueExpression() == null) continue;
            String expr = va.valueExpression();
            Object value;
            if (expr.contains(".")) {
                value = resolveVariable(expr, ctx);
                if (value == null) {
                    LOG.warn("Variable assignment {} not resolvable from context, skipped", va.key());
                    continue;
                }
            } else {
                value = literal(expr);
            }
            ctx.put(va.key(), value);
        }
    }

    /** 字面值：整数字符串 → Integer，否则原样 String。 */
    private Object literal(String expr) {
        try {
            return Integer.parseInt(expr.trim());
        } catch (NumberFormatException e) {
            return expr;
        }
    }

    /** MakeRandom 数值：无 spec → [0,100]；有 spec → [totalSymbol, totalSymbol+diffNumber]（diffNumber 缺省 0）。 */
    private int randomValue(MakeRandomSpec spec) {
        if (spec == null || spec.totalSymbol() == null) {
            return ThreadLocalRandom.current().nextInt(101); // 0-100 默认
        }
        int base = spec.totalSymbol();
        int range = spec.diffNumber() == null ? 0 : spec.diffNumber();
        return base + ThreadLocalRandom.current().nextInt(range + 1);
    }

    /** 把点分表达式（如 "product.Category" / "current.data[0].createdAt"）穿透嵌套 renderContext 取叶子值。 */
    private Object resolveVariable(String expression, Map<String, Object> context) {
        String[] parts = expression.split("\\.");
        Object current = context;
        for (String part : parts) {
            // 数组索引段：data[0] → List 取第 0 个
            int bracket = part.indexOf('[');
            if (bracket >= 0) {
                String field = part.substring(0, bracket);
                int idx = Integer.parseInt(part.substring(bracket + 1, part.length() - 1));
                if (!field.isEmpty()) {
                    if (!(current instanceof Map)) return null;
                    current = ((Map<?, ?>) current).get(field);
                }
                if (!(current instanceof List)) return null;
                List<?> list = (List<?>) current;
                if (idx < 0 || idx >= list.size()) return null;
                current = list.get(idx);
            } else {
                if (!(current instanceof Map)) return null;
                current = ((Map<?, ?>) current).get(part);
            }
        }
        return current;
    }
}
