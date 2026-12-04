package com.mckay.engine.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mckay.engine.cache.CacheService;
import com.mckay.engine.datasource.StrapiClient;
import com.mckay.engine.section.Section;
import com.mckay.engine.section.SectionRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

/**
 * 已发布页签列出（sitemap 数据源）：低层 StrapiClient 直接读 page 集合的 slug/locale/updatedAt，
 * 缓存 + 失败降级空列表。与 LayoutService 同模式（TEMPLATE 段 gate）。
 * 注入方式：由 EngineBeans @Bean pageSlugService() 提供（勿加 @Singleton，否则与 @Bean 冲突双候选）。
 */
public class PageSlugService {
    private static final Logger LOG = LoggerFactory.getLogger(PageSlugService.class);
    static final String CACHE_KEY_PREFIX = "page-slugs:";
    /** 分页扫描取全部已发布页。
     * 注意：不裁剪 fields——locale 是 Strapi i18n 特殊字段，不能进 fields[N]（否则 400 "Invalid key locale"，见 §踩坑17），
     * 只能由全量响应自动带出（§踩坑17 明示）。slug 字段名来自 cms.page-slug-field（site-strapi 小写 slug；legacy 大写 Slug），
     * 查询 URL 用，防 sitemap 空。分页 pageSize=100，单页扫描。 */
    private static final String QUERY = "/api/pages?pagination[pageSize]=100";

    private final StrapiClient client;
    private final SectionRegistry sections;
    private final CacheService cache;
    private final ObjectMapper mapper;
    /** page 集合的 slug 字段名（cms.page-slug-field，默认小写 slug）。 */
    private final String slugField;

    /** 单行页签：documentId + slug + locale + updatedAt（JSON 可反序列化，供缓存）。 */
    public record PageRef(String documentId, String slug, String locale, String updatedAt) {}

    public PageSlugService(StrapiClient client, SectionRegistry sections, CacheService cache, ObjectMapper mapper) {
        this(client, sections, cache, mapper, "slug");
    }

    public PageSlugService(StrapiClient client, SectionRegistry sections, CacheService cache, ObjectMapper mapper,
                           String slugField) {
        this.client = client;
        this.sections = sections;
        this.cache = cache;
        this.mapper = mapper;
        this.slugField = (slugField == null || slugField.isBlank()) ? "slug" : slugField;
    }

    /** 列出已发布页面签；site 为空用 "*" 作缓存 key（交付模式每站独立 Strapi）。带缓存。 */
    public List<PageRef> listPublishedPages(String site) {
        String key = CACHE_KEY_PREFIX + ((site == null || site.isBlank()) ? "*" : site);
        return cache.tryGetValue(key, () -> fetch(), new TypeReference<List<PageRef>>() {});
    }

    /** 从 Strapi 拉全部页签；分区 gate 违规抛 IllegalArgumentException（配置错误 fail-closed），
     * 其余（HTTP 失败/解析失败）降级空列表（boot/渲染永不抛）。 */
    private List<PageRef> fetch() {
        if (!sections.is("page", Section.TEMPLATE)) {
            throw new IllegalArgumentException("page must be TEMPLATE section, got: " + sections.sectionOf("page"));
        }
        try {
            JsonNode root = mapper.readTree(client.get(QUERY));
            JsonNode data = root.path("data");
            if (data == null || !data.isArray()) {
                LOG.warn("page-slugs: unexpected payload shape, returning empty");
                return List.of();
            }
            List<PageRef> out = new ArrayList<>();
            for (JsonNode row : data) {
                // 多候选字段名读取：优先配置的 slugField，兜底小写 slug（legacy 大写 Slug 时行内自带）
                String slug = textAny(row, slugField, "slug");
                if (slug == null || slug.isBlank()) continue; // 无 slug 的页无法生成 URL，跳过
                out.add(new PageRef(
                    text(row, "documentId"),
                    slug,
                    text(row, "locale"),
                    text(row, "updatedAt")));
            }
            return out;
        } catch (Exception e) {
            LOG.warn("page-slugs read failed, returning empty: {}", e.toString());
            return List.of();
        }
    }

    private String text(JsonNode node, String field) {
        if (node == null) return null;
        JsonNode v = node.get(field);
        return v == null || v.isNull() ? null : v.asText();
    }

    /** 多候选字段名读取：legacy 用大写驼峰（Slug），site-strapi 用小写 slug；按序取第一个非空。 */
    private String textAny(JsonNode node, String... fields) {
        for (String f : fields) {
            String v = text(node, f);
            if (v != null && !v.isBlank()) return v;
        }
        return null;
    }
}