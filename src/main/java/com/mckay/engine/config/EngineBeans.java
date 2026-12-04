package com.mckay.engine.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mckay.engine.cache.Cache;
import com.mckay.engine.datasource.CollectionRegistry;
import com.mckay.engine.datasource.LegacyDataSourceParser;
import com.mckay.engine.datasource.StrapiClient;
import com.mckay.engine.datasource.StrapiQueryBuilder;
import com.mckay.engine.datasource.StructuredDataSourceParser;
import com.mckay.engine.mcp.McpTool;
import com.mckay.engine.mcp.McpToolRegistry;
import com.mckay.engine.section.Section;
import com.mckay.engine.section.SectionRegistry;
import com.mckay.engine.section.SectionRegistryService;
import com.mckay.engine.service.LayoutService;
import io.micronaut.context.annotation.Bean;
import io.micronaut.context.annotation.Factory;
import io.micronaut.context.annotation.Value;
import jakarta.annotation.PreDestroy;

import java.util.Map;
import java.util.Set;

/**
 * 引擎 bean 装配：注册表 maps + StrapiClient 需要配置/外部参数，不能靠构造器注入，
 * 由 @Factory 集中提供。默认业务集合先硬编码，Plan 5 接配置/Strapi。
 */
@Factory
public class EngineBeans {

    /** redis.enabled=true 时创建的 Lettuce 后端，@PreDestroy 关闭防连接池泄漏。 */
    private com.mckay.engine.cache.LettuceRedisBackend redisBackend;

    @Bean
    public ObjectMapper objectMapper() {
        return new ObjectMapper();
    }

    /** 优雅关机关闭 Lettuce Redis 连接（redis.enabled=false 时无 backend，no-op）。 */
    @PreDestroy
    public void close() {
        if (redisBackend != null) {
            redisBackend.close();
            redisBackend = null;
        }
    }

    /** collectionName(单数 content-type id) → Strapi plural API 路径。 */
    @Bean
    public CollectionRegistry collectionRegistry(
            @Value("${cms.site-scoped-collections:}") String siteScopedCollectionsCsv) {
        // 共享模式 site-scoping 接线：cms.site-scoped-collections 逗号分隔指定哪些业务集合按 site 隔离
        // （共享 Strapi 场景这些集合带 site 属性）。默认空 = 交付模式（每站独立 Strapi）不注入 site=。
        Set<String> siteScoped = parseCsv(siteScopedCollectionsCsv);
        return new CollectionRegistry(Map.ofEntries(
            Map.entry("page", "pages"),
            Map.entry("ui-component", "ui-components"),
            Map.entry("product", "products"),
            Map.entry("site-config", "site-configs"),
            Map.entry("news-center", "news-centers"),
            Map.entry("material-center", "material-centers"),
            Map.entry("image-gallery", "image-galleries"),
            Map.entry("case", "cases"),
            Map.entry("testimonial", "testimonials"),
            Map.entry("boundary", "boundaries"),
            Map.entry("faq", "faqs")), siteScoped);
    }

    /** 解析逗号分隔配置为有序 Set；空/空白 → 空集；忽略空白项。 */
    static Set<String> parseCsv(String csv) {
        if (csv == null || csv.isBlank()) return Set.of();
        return java.util.Arrays.stream(csv.split(","))
            .map(String::trim)
            .filter(s -> !s.isEmpty())
            .collect(java.util.stream.Collectors.toSet());
    }

    /** collectionName → Section（四段分层）。F4：委托 SectionRegistryService 从 Strapi 配置驱动（默认映射兜底）。 */
    @Bean
    public SectionRegistryService sectionRegistryService(StrapiClient client,
                                                         com.mckay.engine.cache.CacheService cacheService,
                                                         ObjectMapper objectMapper) {
        return new SectionRegistryService(client, cacheService, objectMapper);
    }

    /** 整页布局读取（TEMPLATE 段）。@Bean 提供（勿加 @Singleton 防双候选）。 */
    @Bean
    public LayoutService layoutService(StrapiClient client,
                                       SectionRegistry sectionRegistry,
                                       com.mckay.engine.cache.CacheService cacheService,
                                       ObjectMapper objectMapper) {
        return new LayoutService(client, sectionRegistry, cacheService, objectMapper);
    }

    /** 已发布页签列出（sitemap 数据源，TEMPLATE 段）。@Bean 提供（勿加 @Singleton 防双候选）。 */
    @Bean
    public com.mckay.engine.service.PageSlugService pageSlugService(StrapiClient client,
                                                                    SectionRegistry sectionRegistry,
                                                                    com.mckay.engine.cache.CacheService cacheService,
                                                                    ObjectMapper objectMapper,
                                                                    @Value("${cms.page-slug-field:slug}") String slugField) {
        return new com.mckay.engine.service.PageSlugService(client, sectionRegistry, cacheService, objectMapper, slugField);
    }

    /** SEO/GEO/GDO 营销结构化数据 + 索引生成（设计 §7.2）。baseUrl = 引擎对外域名/端口。 */
    @Bean
    public com.mckay.engine.service.SeoService seoService(
            com.mckay.engine.service.SiteConfigService siteConfigService,
            com.mckay.engine.service.PageSlugService pageSlugService,
            @Value("${seo.base-url:http://localhost:18080}") String baseUrl,
            @Value("${cms.site:}") String site,
            ObjectMapper objectMapper) {
        return new com.mckay.engine.service.SeoService(siteConfigService, pageSlugService, baseUrl, site, objectMapper);
    }

    /** 自定义表单读取 + 渲染（BUSINESS 段）。@Bean 提供（勿加 @Singleton 防双候选）。 */
    @Bean
    public com.mckay.engine.service.FormService formService(StrapiClient client,
                                                            SectionRegistry sectionRegistry,
                                                            com.mckay.engine.cache.CacheService cacheService,
                                                            ObjectMapper objectMapper,
                                                            com.mckay.engine.service.CaptchaService captchaService) {
        return new com.mckay.engine.service.FormService(client, sectionRegistry, cacheService, objectMapper, captchaService);
    }

    /** 表单提交限流（per-IP 窗口计数器）。@Bean 提供（勿加 @Singleton 防双候选）。 */
    @Bean
    public com.mckay.engine.service.RateLimitService rateLimitService(
            com.mckay.engine.cache.CacheService cacheService,
            @Value("${form.rate-limit.max:3}") int max,
            @Value("${form.rate-limit.window-seconds:600}") long windowSeconds) {
        return new com.mckay.engine.service.RateLimitService(cacheService, max, windowSeconds);
    }

    /** 表单验证码（§8.3 校验链第一步）：一次性 token，TTL 可配。@Bean 提供（勿加 @Singleton 防双候选）。 */
    @Bean
    public com.mckay.engine.service.CaptchaService captchaService(
            com.mckay.engine.cache.CacheService cacheService,
            @Value("${form.captcha.ttl-seconds:300}") long ttlSeconds) {
        return new com.mckay.engine.service.CaptchaService(cacheService, ttlSeconds);
    }

    /** 邮件通知 路B（§8.3/D9）：best-effort POST 渲染邮件到独立 email 微服务。@Bean 提供。 */
    @Bean
    public com.mckay.engine.service.MailService mailService(
            ObjectMapper objectMapper,
            @Value("${email.send-url:http://site-email:5000/api/send}") String sendUrl,
            @Value("${email.api-token:}") String emailApiToken) {
        return new com.mckay.engine.service.MailService(objectMapper, sendUrl, emailApiToken);
    }

    /** 翻译服务（i18n §10/D10 pass-1）：从 site-config translations JSON 解析按 locale 翻译表。@Bean 提供。 */
    @Bean
    public com.mckay.engine.service.TranslationService translationService(
            com.mckay.engine.service.SiteConfigService siteConfigService) {
        return new com.mckay.engine.service.TranslationService(siteConfigService);
    }

    /** 站点注册表（§19 AI 路由表）：从 site-config 列出/取单个站点档案。@Bean 提供。 */
    @Bean
    public com.mckay.engine.service.SiteRegistryService siteRegistryService(
            com.mckay.engine.service.SiteConfigService siteConfigService) {
        return new com.mckay.engine.service.SiteRegistryService(siteConfigService);
    }

    /** 多租户站点解析策略（P4）：platform-domain 设置 → Host 优先+Fixed 回退；否则单站 Fixed。@Bean 提供。 */
    @Bean
    public com.mckay.engine.service.SiteResolver siteResolver(
            @Value("${cms.platform-domain:}") String platformDomain,
            @Value("${cms.site:}") String site) {
        if (platformDomain.isBlank()) {
            return com.mckay.engine.service.SiteResolver.fixed(site);
        }
        return com.mckay.engine.service.SiteResolver.composite(
            com.mckay.engine.service.SiteResolver.host(platformDomain),
            com.mckay.engine.service.SiteResolver.fixed(site));
    }

    /** legacy SEO head 数据（site-configuration 单例 SiteSEOConfig）：读 legacy 集合 → 缓存 → 空 Map 降级。
     * @Bean 提供（勿加 @Singleton 防双候选）。集合名可配（cms.site-seo-config-collection，默认 site-configuration）。 */
    @Bean
    public com.mckay.engine.service.SiteConfigurationLegacyService siteConfigurationLegacyService(
            StrapiClient client,
            com.mckay.engine.cache.CacheService cacheService,
            ObjectMapper objectMapper,
            @Value("${cms.site-seo-config-collection:site-configuration}") String collection) {
        return new com.mckay.engine.service.SiteConfigurationLegacyService(client, cacheService, objectMapper, collection);
    }

    /** 自定义表单提交（询盘线索，FEEDBACK 段）。@Bean 提供（勿加 @Singleton 防双候选）。 */
    @Bean
    public com.mckay.engine.service.FormSubmissionService formSubmissionService(
            com.mckay.engine.service.FormService formService,
            com.mckay.engine.service.RateLimitService rateLimit,
            StrapiClient client,
            ObjectMapper objectMapper,
            com.mckay.engine.service.MailService mailService,
            com.mckay.engine.render.LiquidProcessor liquidProcessor,
            com.mckay.engine.service.CaptchaService captchaService) {
        return new com.mckay.engine.service.FormSubmissionService(formService, rateLimit, client, objectMapper,
            mailService, liquidProcessor, captchaService);
    }

    /** collectionName → Section（四段分层）。F4：动态委托 SectionRegistryService::current（Strapi 配置覆盖默认）。 */
    @Bean
    public SectionRegistry sectionRegistry(SectionRegistryService sectionRegistryService) {
        return new SectionRegistry(sectionRegistryService::current);
    }

    @Bean
    public StrapiQueryBuilder strapiQueryBuilder(CollectionRegistry registry) {
        return new StrapiQueryBuilder(registry);
    }

    /** legacy api_mapping_url → 结构化 DataSource 解析器（Plan 6 §5）。 */
    @Bean
    public LegacyDataSourceParser legacyDataSourceParser(CollectionRegistry registry) {
        return new LegacyDataSourceParser(registry);
    }

    /** 显式结构化 dataSource parser（无状态可复用）：StrapiDataService 自持一个，MCP 编译工具共用。 */
    @Bean
    public StructuredDataSourceParser structuredDataSourceParser() {
        return new StructuredDataSourceParser();
    }

    /** MCP 渲染原语工具注册表：收集所有 McpTool bean（@Singleton 工具），按 name 索引。 */
    @Bean
    public McpToolRegistry mcpToolRegistry(java.util.List<McpTool> tools) {
        return new McpToolRegistry(tools);
    }

    /** Strapi REST 客户端：base-url/token/认证模式从配置注入（缺省值保证应用可 boot，Plan 5 接真实配置）。数据层按路径缓存。
     * 认证默认 bearer：本平台 site-strapi/legacy 都用 content-api `Authorization: Bearer`；旧 Example headless-cms
     * 的 x-api-token 需显式 `-Dcms.auth-mode=x-api-token`。 */
    @Bean
    public StrapiClient strapiClient(@Value("${cms.base-url:http://localhost:1337}") String baseUrl,
                                     @Value("${cms.token:test-token}") String apiToken,
                                     @Value("${cms.auth-mode:bearer}") String authMode,
                                     com.mckay.engine.cache.CacheService cacheService) {
        return new StrapiClient(baseUrl, apiToken, authMode, cacheService);
    }

    /** 缓存后端：redis.enabled=true 用 Lettuce（存字段供 @PreDestroy 关闭）；默认/测试用 InMemoryCache。 */
    @Bean
    public Cache cache(@Value("${redis.enabled:false}") boolean redisEnabled,
                       @Value("${redis.uri:redis://localhost:6379}") String redisUri,
                       @Value("${cms.site:}") String site,
                       @Value("${cms.platform-domain:}") String platformDomain) {
        if (redisEnabled) {
            // 共享 Redis 多实例 key 交叉污染防护：key 需站点作用域分隔。
            // 单站靠 cms.site；多租户靠 cms.platform-domain（site 按 Host 解析，缓存 key 已含 :site=）。
            boolean hasSiteKey = (site != null && !site.isBlank())
                || (platformDomain != null && !platformDomain.isBlank());
            if (!hasSiteKey) {
                throw new IllegalArgumentException(
                    "redis.enabled=true requires cms.site or cms.platform-domain (shared Redis needs site-scoped cache keys)");
            }
            this.redisBackend = new com.mckay.engine.cache.LettuceRedisBackend(redisUri);
            return new com.mckay.engine.cache.RedisCache(this.redisBackend);
        }
        return new com.mckay.engine.cache.InMemoryCache();
    }

    /** 缓存服务：JSON 序列化 + 默认 TTL。 */
    @Bean
    public com.mckay.engine.cache.CacheService cacheService(Cache cache,
                                                            ObjectMapper objectMapper,
                                                            @Value("${cache.default-timeout:300}") long ttlSeconds) {
        return new com.mckay.engine.cache.CacheService(cache, objectMapper, ttlSeconds);
    }
}
