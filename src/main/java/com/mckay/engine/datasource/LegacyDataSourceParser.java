package com.mckay.engine.datasource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

/** 解析 legacy api_mapping_url 字符串 → 结构化 DataSource（spec §5）。纯函数，无 IO。 */
public class LegacyDataSourceParser {
    private static final Logger LOG = LoggerFactory.getLogger(LegacyDataSourceParser.class);

    private final CollectionRegistry registry;

    public LegacyDataSourceParser(CollectionRegistry registry) {
        this.registry = registry;
    }

    /** 解析 /api/{plural}?k=v&k2=v2 → DataSource。locale 丢弃（引擎注入当前 locale）。未知参数忽略+warn。 */
    public DataSource parse(String url) {
        if (url == null || url.isEmpty()) {
            throw new IllegalArgumentException("Empty api_mapping_url");
        }
        String pathPart = url;
        String queryPart = null;
        int qIdx = url.indexOf('?');
        if (qIdx >= 0) {
            pathPart = url.substring(0, qIdx);
            queryPart = url.substring(qIdx + 1);
        }
        String apiPrefix = "/api/";
        if (!pathPart.startsWith(apiPrefix)) {
            throw new IllegalArgumentException("Unsupported path (not /api/...): " + url);
        }
        String plural = pathPart.substring(apiPrefix.length());
        String collectionName = registry.singularName(plural);

        List<DataSourceField> fields = new ArrayList<>();
        List<QueryFilter> filters = new ArrayList<>();
        List<QuerySort> sorts = new ArrayList<>();
        Integer start = null, limit = null, page = null, pageSize = null;
        Boolean withCount = null;
        String startExpression = null, pageExpression = null;

        if (queryPart != null && !queryPart.isEmpty()) {
            String[] pairs = queryPart.split("&");
            for (String pair : pairs) {
                int eq = pair.indexOf('=');
                if (eq < 0) continue;
                String key = pair.substring(0, eq);
                String value = pair.substring(eq + 1);
                if (key.startsWith("populate")) {
                    if (value.equals("*")) {
                        fields.add(new DataSourceField("*"));
                    } else if (!fields.contains(new DataSourceField("*"))) {
                        fields.add(new DataSourceField(value));
                    }
                } else if (key.startsWith("filters[")) {
                    QueryFilter f = parseFilter(key, value);
                    if (f != null) filters.add(f);
                } else if (key.startsWith("sort")) {
                    String[] fd = value.split(":");
                    sorts.add(new QuerySort(fd[0], fd.length > 1 ? fd[1] : "asc"));
                } else if (key.startsWith("pagination[")) {
                    if (!key.endsWith("]") || key.length() <= "pagination[".length() + 1) {
                        LOG.warn("Malformed pagination key {} ignored", key);
                        continue;
                    }
                    String inner = key.substring("pagination[".length(), key.length() - 1);
                    try {
                        switch (inner) {
                            case "page" -> { if (isVar(value)) pageExpression = value; else page = Integer.parseInt(value); }
                            case "pageSize" -> pageSize = Integer.parseInt(value);
                            case "withCount" -> withCount = value.equals("1") || value.equalsIgnoreCase("true");
                            case "start" -> { if (isVar(value)) startExpression = value; else start = Integer.parseInt(value); }
                            case "limit" -> limit = Integer.parseInt(value);
                            default -> LOG.warn("Unsupported pagination param {} in {}", inner, url);
                        }
                    } catch (NumberFormatException e) {
                        LOG.warn("Malformed pagination value {}={} in {}", inner, value, url);
                    }
                } else if (key.equals("locale")) {
                    // 丢弃：引擎自动注入当前 locale
                } else {
                    LOG.warn("Ignoring unknown query param {} in {}", key, url);
                }
            }
        }

        QueryPagination pagination = (start != null || limit != null || page != null || pageSize != null
            || withCount != null || startExpression != null || pageExpression != null)
            ? new QueryPagination(start, limit, page, pageSize, withCount, startExpression, pageExpression)
            : null;

        return new DataSource(SourceType.COLLECTION, collectionName, fields, filters, sorts, pagination, null, null);
    }

    private QueryFilter parseFilter(String key, String value) {
        // key 形如 filters[Field][$op] 或 filters[Field][$op][i]
        if (!key.endsWith("]") || key.length() <= "filters[".length() + 1) {
            LOG.warn("Malformed filter key {} ignored", key);
            return null;
        }
        String inner = key.substring("filters[".length(), key.length() - 1);
        String[] parts = inner.split("\\]\\[");
        String field = parts[0];
        String op = parts.length > 1 ? parts[1].replace("$", "") : "eq";
        // 数组索引 [i] → 折叠为无索引（语义等价）；非 0 索引告警，避免多值语义静默损坏
        if (parts.length > 2) {
            try {
                int idx = Integer.parseInt(parts[2]);
                if (idx > 0) LOG.warn("Multi-index filter folded (index {}) for {}", idx, key);
            } catch (NumberFormatException ignored) {
                LOG.warn("Non-numeric filter index in {}", key);
            }
        }
        String literal = value;
        if (isVar(value)) {
            String expr = value.substring(2, value.length() - 1); // 去掉 ${ }
            String qsKey = expr;
            String defaultVal = null;
            if (expr.contains(":")) {
                String[] ep = expr.split(":", 2);
                qsKey = ep[0];
                defaultVal = ep[1];
            }
            if (expr.contains(".")) {
                // 点分路径（如 current.data[0].createdAt）→ FROM_VARIABLE
                return new QueryFilter(field, op, FilterValueSource.FROM_VARIABLE, null, expr, null);
            }
            return new QueryFilter(field, op, FilterValueSource.FROM_QUERY_STRING, defaultVal, null, qsKey);
        }
        return new QueryFilter(field, op, FilterValueSource.LITERAL, literal, null, null);
    }

    private boolean isVar(String v) {
        return v != null && v.startsWith("${") && v.endsWith("}");
    }
}
