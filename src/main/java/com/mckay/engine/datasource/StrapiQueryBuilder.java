package com.mckay.engine.datasource;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** 把结构化 DataSource 编译成 Strapi REST 查询 URL。本期仅支持 LITERAL 值源。 */
public class StrapiQueryBuilder {
    private static final Set<String> VALID_OPERATORS =
        Set.of("eq", "ne", "contains", "startsWith", "endsWith", "gt", "gte", "lt", "lte", "in");
    private static final Set<String> VALID_DIRECTIONS = Set.of("asc", "desc");

    private final CollectionRegistry registry;

    public StrapiQueryBuilder(CollectionRegistry registry) {
        this.registry = registry;
    }

    /** 编译 DataSource → Strapi REST URL（含 locale 注入）。 */
    public String build(DataSource ds, String locale) {
        return build(ds, locale, null);
    }

    /** 编译 DataSource → Strapi REST URL（含 locale 注入 + 可选 site 作用域）。 */
    public String build(DataSource ds, String locale, String site) {
        String plural = registry.pluralPath(ds.collectionName());
        StringBuilder sb = new StringBuilder("/api/").append(plural);

        if (ds.sourceType() == SourceType.SINGLE_OBJECT) {
            if (ds.currentObjectId() == null || ds.currentObjectId().isEmpty()) {
                throw new IllegalArgumentException(
                    "SINGLE_OBJECT requires currentObjectId: " + ds.collectionName());
            }
            if (ds.currentObjectIsSlug()) {
                // 业务 slug 模式：按 filters[slug][$eq] 查（详情 URL 末段是业务 slug 而非 documentId）。
                String slugFilter = "filters[slug][$eq]=" + encode(ds.currentObjectId());
                return sb.append("?").append(slugFilter)
                    .append(locale != null && !locale.isEmpty() ? "&locale=" + encode(locale) : "")
                    .toString();
            }
            sb.append("/").append(encode(ds.currentObjectId()));
            if (locale != null && !locale.isEmpty()) sb.append("?locale=").append(locale);
            return sb.toString();
        }

        List<String> params = new ArrayList<>();
        if (locale != null && !locale.isEmpty()) params.add("locale=" + locale);
        // site 作用域仅对注册为 site-scoped 的集合生效（共享 Strapi 场景集合带 site 属性）。
        // 交付模式（引擎自己的每站 Strapi，如 site-strapi）业务集合无 site 属性，注入裸 site= 会 400。
        if (site != null && !site.isEmpty() && registry.isSiteScoped(ds.collectionName())) {
            params.add("site=" + site);
        }

        if (ds.fields() != null) {
            for (int i = 0; i < ds.fields().size(); i++) {
                DataSourceField field = ds.fields().get(i);
                String fieldName = field.fieldName();
                if (fieldName.equals("*")) {
                    params.add("populate=*");
                } else if (field.isRelation()) {
                    // relation/media 字段用 populate[i]（fields[i] 对 relation 返回 400）。
                    params.add("populate[" + i + "]=" + encode(fieldName));
                } else {
                    // Strapi v5: fields[N] 选择标量属性；populate 只接受关系/媒体（populate[0]=name 对
                    // 标量字段返回 400 "Invalid key name"，真实 Strapi 实测确认）。
                    params.add("fields[" + i + "]=" + encode(fieldName));
                }
            }
        }
        if (ds.filters() != null) {
            for (QueryFilter f : ds.filters()) {
                if (f.valueSource() != FilterValueSource.LITERAL) {
                    throw new IllegalArgumentException(
                        "Non-literal filter needs render context: field=" + f.field()
                        + " valueSource=" + f.valueSource());
                }
                if (!VALID_OPERATORS.contains(f.operator())) {
                    throw new IllegalArgumentException("Invalid filter operator: " + f.operator());
                }
                String encField = encode(f.field());
                if ("in".equals(f.operator())) {
                    String[] values = f.literalValue().split(",");
                    for (int i = 0; i < values.length; i++) {
                        params.add("filters[" + encField + "][$in][" + i + "]=" + encode(values[i]));
                    }
                } else {
                    params.add("filters[" + encField + "][$" + f.operator() + "]=" + encode(f.literalValue()));
                }
            }
        }
        if (ds.sort() != null) {
            for (int i = 0; i < ds.sort().size(); i++) {
                QuerySort s = ds.sort().get(i);
                if (!VALID_DIRECTIONS.contains(s.direction())) {
                    throw new IllegalArgumentException("Invalid sort direction: " + s.direction());
                }
                params.add("sort[" + i + "]=" + encode(s.field()) + ":" + s.direction());
            }
        }
        if (ds.pagination() != null) {
            if (ds.pagination().startExpression() != null) {
                throw new IllegalArgumentException("startExpression must be resolved before build: " + ds.pagination().startExpression());
            }
            if (ds.pagination().pageExpression() != null) {
                throw new IllegalArgumentException("pageExpression must be resolved before build: " + ds.pagination().pageExpression());
            }
            if (ds.pagination().start() != null && ds.pagination().page() != null) {
                throw new IllegalArgumentException("Cannot use both page-based and offset-based pagination: " + ds.pagination());
            }
            if (ds.pagination().page() != null) params.add("pagination[page]=" + ds.pagination().page());
            if (ds.pagination().pageSize() != null) params.add("pagination[pageSize]=" + ds.pagination().pageSize());
            if (ds.pagination().withCount() != null) params.add("pagination[withCount]=" + (ds.pagination().withCount() ? 1 : 0));
            if (ds.pagination().limit() != null) params.add("pagination[limit]=" + ds.pagination().limit());
            if (ds.pagination().start() != null) params.add("pagination[start]=" + ds.pagination().start());
        }

        return sb.append(params.isEmpty() ? "" : "?").append(String.join("&", params)).toString();
    }

    /** 编码配置输入（字段名 / literal 值），空格用 %20 而非 +。 */
    private static String encode(String raw) {
        return URLEncoder.encode(raw, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
