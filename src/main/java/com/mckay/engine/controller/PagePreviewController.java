package com.mckay.engine.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mckay.engine.datasource.DataSourceOverride;
import com.mckay.engine.service.PageRenderer;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Post;
import jakarta.inject.Inject;

import java.util.HashMap;
import java.util.Map;

/**
 * 页面级预览端点：POST /internal-api/page/preview（设计 §6.4/§6.8），供 Strapi admin 的
 * DataSource 编辑 UI 预览面板（iframe）调用。
 *
 * 语义与 MCP site_preview_page 工具对齐：调 {@link PageRenderer#renderPreview}（fresh，
 * 跳过 HTML/negative 缓存读写），页面不存在返回 404。
 *
 * 请求体（JSON）：
 * <pre>
 * {
 *   "documentId": "...",            // 预留（预览面板按 slug 渲染；当前以 slug 为准）
 *   "locale": "en",
 *   "slug": "home",                  // 页标识，renderPreview 主键
 *   "site": "demo-site",             // 站点作用域
 *   "itemSlug": "prod-1",            // 供 FromSlug 详情页（可空）
 *   "queryParams": { "category": "fittings" },  // 模拟 FromQueryString（透传）
 *   "dataSourceOverrides": { ... },  // §6.4 按变量覆盖——当下 renderPreview 尚不支持，接收但忽略
 *   "contextObject": { ... }         // §6.4 模拟 FromVariable 当前对象——同上，接收但忽略
 * }
 * </pre>
 *
 * 返回：200 text/html 渲染后的整页；页面不存在 → 404。认证：与 PageController/CustomFormController
 * 等现有 HTTP API 一致，无鉴权（admin 面板经内网/nginx 调用）。
 */
@Controller
public class PagePreviewController {
    private final PageRenderer renderer;
    private final ObjectMapper mapper;

    /** 便捷构造（默认 mapper）。 */
    public PagePreviewController(PageRenderer renderer) {
        this(renderer, new ObjectMapper());
    }

    @Inject
    public PagePreviewController(PageRenderer renderer, ObjectMapper mapper) {
        this.renderer = renderer;
        this.mapper = mapper;
    }

    /** POST /internal-api/page/preview：解析 JSON body → 委托可测的 preview(...)。 */
    @Post(value = "/internal-api/page/preview", consumes = MediaType.APPLICATION_JSON)
    public HttpResponse<String> route(@Body JsonNode body) {
        String locale = text(body, "locale");
        String slug = text(body, "slug");
        String site = text(body, "site");
        String itemSlug = text(body, "itemSlug");
        // §6.4 dataSourceOverrides / contextObject：按 symbol 覆盖 DataSource 结果 / 注入 FromVariable 当前对象
        Map<String, String> queryParams = parseQueryParams(body.path("queryParams"));
        Map<String, Object> overrides = parseOverrides(body.path("dataSourceOverrides"));
        Map<String, Object> contextObject = parseContextObject(body.path("contextObject"));
        String html = preview(locale, slug, site, itemSlug, queryParams, overrides, contextObject);
        return html == null
            ? HttpResponse.notFound()
            : HttpResponse.ok(html).contentType("text/html; charset=UTF-8");
    }

    /** 可测方法：渲染 preview HTML；页面不存在返回 null（route 层转 404）。旧签名（无覆盖）保留。 */
    public String preview(String locale, String slug, String site, String itemSlug,
                          Map<String, String> queryParams) {
        return preview(locale, slug, site, itemSlug, queryParams, null, null);
    }

    /** 可测方法 + §6.4 覆盖：dataSourceOverrides / contextObject 透传给 renderPreview。 */
    public String preview(String locale, String slug, String site, String itemSlug,
                          Map<String, String> queryParams,
                          Map<String, Object> dataSourceOverrides,
                          Map<String, Object> contextObject) {
        return renderer.renderPreview(locale, slug, queryParams, site, itemSlug, dataSourceOverrides, contextObject);
    }

    /** 取 JSON 字段字符串；缺省/null → null。 */
    private String text(JsonNode node, String field) {
        if (node == null || !node.has(field)) return null;
        JsonNode v = node.get(field);
        return (v == null || v.isNull()) ? null : v.asText();
    }

    /** 解析 queryParams 对象字段 → key/value 映射（对齐 MCP site_preview_page）。非对象 → 空 map。 */
    private Map<String, String> parseQueryParams(JsonNode qp) {
        Map<String, String> out = new HashMap<>();
        if (qp != null && qp.isObject()) {
            qp.fields().forEachRemaining(e -> out.put(e.getKey(), e.getValue().asText()));
        }
        return out;
    }

    /**
     * 解析 §6.4 dataSourceOverrides：{ symbol: { mode, value?, documentId?, limit? } } → 按 symbol 映射覆盖。
     * 无 mode → 整个对象视为字面覆盖值（DataSourceOverride.fromMap 处理）。非对象 → 空 map。
     */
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

    /** 解析 contextObject：模拟 FromVariable 当前对象，注入 renderContext variables。非对象 → 空 map。 */
    private Map<String, Object> parseContextObject(JsonNode node) {
        if (node == null || !node.isObject()) return Map.of();
        @SuppressWarnings("unchecked")
        Map<String, Object> map = mapper.convertValue(node, Map.class);
        return map;
    }
}