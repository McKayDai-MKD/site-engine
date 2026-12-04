package com.mckay.engine.section;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mckay.engine.cache.CacheService;
import com.mckay.engine.datasource.StrapiClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.Map;

/**
 * section-registry 读取（F4：SectionRegistry 从 Strapi 配置驱动）。
 *
 * 绕过 SectionRegistry gate：用低层 StrapiClient.get() 直接读 /api/section-registries，
 * 避免循环依赖（section-registry 是引擎 meta-config，自身不分配分区；DataSourceExecutor
 * 引用它时抛 "Unknown collection" fail-closed）。
 *
 * 默认映射（defaultSections）与 EngineBeans 原硬编码一致，Strapi 行按 collectionName 覆盖；
 * 新增集合追加，未列出保留默认。Strapi 空/错误/500 → 只用默认，boot 永不抛。
 *
 * 注入方式：由 EngineBeans @Bean sectionRegistryService() 提供（勿加 @Singleton，否则与 @Bean 冲突双候选）。
 */
public class SectionRegistryService {
    private static final Logger LOG = LoggerFactory.getLogger(SectionRegistryService.class);
    /** 默认映射：与 EngineBeans 原硬编码一致（四段分层）。 */
    static final Map<String, Section> DEFAULT_SECTIONS = Map.ofEntries(
        Map.entry("page", Section.TEMPLATE),
        Map.entry("ui-component", Section.TEMPLATE),
        Map.entry("page-layout", Section.TEMPLATE),
        Map.entry("product", Section.BUSINESS),
        Map.entry("site-config", Section.SYSTEM),
        Map.entry("news-center", Section.BUSINESS),
        Map.entry("material-center", Section.BUSINESS),
        Map.entry("image-gallery", Section.BUSINESS),
        Map.entry("case", Section.BUSINESS),
        Map.entry("testimonial", Section.BUSINESS),
        Map.entry("boundary", Section.BUSINESS),
        Map.entry("faq", Section.BUSINESS));

    private static final String QUERY = "/api/section-registries?pagination[pageSize]=100";
    private static final String CACHE_KEY = "section-registry";

    private final StrapiClient client;
    private final CacheService cache;
    private final ObjectMapper mapper;

    public SectionRegistryService(StrapiClient client, CacheService cache, ObjectMapper mapper) {
        this.client = client;
        this.cache = cache;
        this.mapper = mapper;
    }

    /** 当前 collectionName→Section 映射（Strapi 覆盖合并到默认；缓存 + 降级兜底）。 */
    public Map<String, Section> current() {
        return cache.tryGetValue(CACHE_KEY, this::load, new com.fasterxml.jackson.core.type.TypeReference<Map<String, Section>>() {});
    }

    /** 从 Strapi 拉 section-registries 合并到默认；失败/空 → 只用默认。 */
    private Map<String, Section> load() {
        Map<String, Section> merged = new HashMap<>(DEFAULT_SECTIONS);
        try {
            JsonNode root = mapper.readTree(client.get(QUERY));
            JsonNode data = root.path("data");
            if (data == null || !data.isArray()) {
                LOG.warn("section-registry: unexpected payload shape, using defaults");
                return merged;
            }
            for (JsonNode row : data) {
                String collectionName = row.path("collectionName").asText(null);
                String sectionStr = row.path("section").asText(null);
                if (collectionName == null || collectionName.isEmpty()) {
                    LOG.warn("section-registry: row missing collectionName, skipped");
                    continue;
                }
                Section section = parseSection(collectionName, sectionStr);
                if (section != null) {
                    merged.put(collectionName, section);
                }
            }
        } catch (Exception e) {
            LOG.warn("section-registry read failed, using defaults: {}", e.toString());
        }
        return merged;
    }

    /** 解析 section 枚举；非法值 → warn 并返回 null（跳过该行）。 */
    private Section parseSection(String collectionName, String sectionStr) {
        if (sectionStr == null || sectionStr.isEmpty()) {
            LOG.warn("section-registry: {} missing section, skipped", collectionName);
            return null;
        }
        try {
            return Section.valueOf(sectionStr);
        } catch (IllegalArgumentException e) {
            LOG.warn("section-registry: {} has unknown section '{}', skipped", collectionName, sectionStr);
            return null;
        }
    }
}