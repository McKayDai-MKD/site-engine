package com.mckay.engine.service;

import com.mckay.engine.cache.CacheService;
import com.mckay.engine.datasource.DataSource;
import com.mckay.engine.datasource.DataSourceExecutor;
import com.mckay.engine.datasource.DataSourceOverride;
import com.mckay.engine.datasource.SourceType;
import com.mckay.engine.datasource.StrapiQueryException;
import com.mckay.engine.model.ImgConfig;
import com.mckay.engine.model.Page;
import com.mckay.engine.model.PageLayout;
import com.mckay.engine.model.SiteConfiguration;
import com.mckay.engine.model.UiComponent;
import com.mckay.engine.render.TemplateEngine;
import com.mckay.engine.util.CacheKeyGenerator;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** 编排：getPage → getUiComponents → 每个 DataSource 执行并绑定到 referenceIdentitySymbol → TemplateEngine.render。 */
@Singleton
public class PageRenderer {
    private static final Logger LOG = LoggerFactory.getLogger(PageRenderer.class);

    private final StrapiDataService dataService;
    private final DataSourceExecutor executor;
    private final TemplateEngine templateEngine;
    private final CacheService cacheService;
    private final SiteConfigService siteConfigService; // null = 不注入 siteConfig（测试）
    private final LayoutService layoutService; // null = 无整页布局（内容块直出，测试/无布局）
    /** 缺失页 negative cache marker 的短 TTL 秒（默认 10s，@Value 可配）。 */
    private final long negativeTtlSeconds;
    private final TranslationService translationService; // null = 不注入 translations（测试/无 i18n）
    private final SiteConfigurationLegacyService siteConfigurationLegacyService; // null = 不注入 ctx.site（测试/无 legacy）

    /** 便捷构造：不带缓存（默认渲染，直接走 renderFresh），不注入 siteConfig/layout。 */
    public PageRenderer(StrapiDataService dataService, DataSourceExecutor executor, TemplateEngine templateEngine) {
        this(dataService, executor, templateEngine, null, null, 10, null, null, null);
    }

    /** 便捷构造：带 HTML 缓存，不注入 siteConfig/layout。cacheService 为 null 时走无缓存渲染。 */
    public PageRenderer(StrapiDataService dataService, DataSourceExecutor executor, TemplateEngine templateEngine,
                        CacheService cacheService) {
        this(dataService, executor, templateEngine, cacheService, null, 10, null, null, null);
    }

    /** 便捷构造：带 HTML 缓存 + siteConfig。无 layout。negative TTL 用默认 10。 */
    public PageRenderer(StrapiDataService dataService, DataSourceExecutor executor, TemplateEngine templateEngine,
                        CacheService cacheService, SiteConfigService siteConfigService) {
        this(dataService, executor, templateEngine, cacheService, siteConfigService, 10, null, null, null);
    }

    /** 便捷构造：带 HTML 缓存 + siteConfig + layout（整页布局 E2E 测试用）。negative TTL 用默认 10。 */
    public PageRenderer(StrapiDataService dataService, DataSourceExecutor executor, TemplateEngine templateEngine,
                        CacheService cacheService, SiteConfigService siteConfigService,
                        LayoutService layoutService) {
        this(dataService, executor, templateEngine, cacheService, siteConfigService, 10, layoutService, null, null);
    }

    /** 便捷构造：带 HTML 缓存 + siteConfig + legacy site-configuration（ctx.site 注入测试用）。无 layout。 */
    public PageRenderer(StrapiDataService dataService, DataSourceExecutor executor, TemplateEngine templateEngine,
                        CacheService cacheService, SiteConfigService siteConfigService,
                        SiteConfigurationLegacyService siteConfigurationLegacyService) {
        this(dataService, executor, templateEngine, cacheService, siteConfigService, 10, null, null, siteConfigurationLegacyService);
    }

    /** 便捷构造：带 HTML 缓存 + siteConfig + 显式 negative TTL。无 layout。 */
    public PageRenderer(StrapiDataService dataService, DataSourceExecutor executor, TemplateEngine templateEngine,
                        CacheService cacheService, SiteConfigService siteConfigService,
                        @io.micronaut.context.annotation.Value("${cache.negative-ttl:10}") long negativeTtlSeconds) {
        this(dataService, executor, templateEngine, cacheService, siteConfigService, negativeTtlSeconds, null, null, null);
    }

    /** 便捷构造：带 HTML 缓存 + siteConfig + translations（i18n 注入测试用）。无 layout，默认 negative TTL。 */
    public PageRenderer(StrapiDataService dataService, DataSourceExecutor executor, TemplateEngine templateEngine,
                        CacheService cacheService, SiteConfigService siteConfigService,
                        TranslationService translationService) {
        this(dataService, executor, templateEngine, cacheService, siteConfigService, 10, null, translationService, null);
    }

    /**
     * @Inject 构造：带 HTML 缓存 + siteConfig + 整页布局 + translations 注入。cacheService/siteConfigService/
     * layoutService/translationService 为 null 时降级（测试用）。layoutService 非空时按 locale 取整页布局并包裹页面内容。
     */
    @Inject
    public PageRenderer(StrapiDataService dataService, DataSourceExecutor executor, TemplateEngine templateEngine,
                        CacheService cacheService, SiteConfigService siteConfigService,
                        @io.micronaut.context.annotation.Value("${cache.negative-ttl:10}") long negativeTtlSeconds,
                        LayoutService layoutService,
                        TranslationService translationService,
                        SiteConfigurationLegacyService siteConfigurationLegacyService) {
        this.dataService = dataService;
        this.executor = executor;
        this.templateEngine = templateEngine;
        this.cacheService = cacheService;
        this.siteConfigService = siteConfigService;
        this.layoutService = layoutService;
        this.negativeTtlSeconds = negativeTtlSeconds;
        this.translationService = translationService;
        this.siteConfigurationLegacyService = siteConfigurationLegacyService;
    }

    /** 渲染页面（无详情条目），返回 HTML；页面不存在返回 null。 */
    public String render(String locale, String slug, Map<String, String> queryParams, String site) {
        return render(locale, slug, queryParams, site, null);
    }

    /** 渲染页面，返回 HTML；页面不存在返回 null。带 HTML 缓存（降级渲染不写缓存）。itemSlug 供 FromSlug 详情页。 */
    public String render(String locale, String slug, Map<String, String> queryParams, String site, String itemSlug) {
        return render(locale, slug, queryParams, site, itemSlug, null);
    }

    /** 渲染页面 + 设备上下文（§17.2 ③）：deviceContext 注入 Liquid 供模板体验分支。null → 桌面默认。 */
    public String render(String locale, String slug, Map<String, String> queryParams, String site, String itemSlug,
                         Map<String, Object> deviceContext) {
        // 归一化 queryParams：剔除 null/空值，保证缓存 key 与 renderFresh 渲染输入 1:1。
        // 否则 ?category= 与 {} 会得到相同 key 但 DataSourceExecutor 会为后者产生 category="" 过滤 → 错缓存命中。
        Map<String, String> normalized = normalizeParams(queryParams);
        // 整页布局：按 locale 取布局，templateCode 变化 → layoutVersion → 缓存 key 不同（旧布局 HTML 不残留）。
        PageLayout layout = (layoutService == null) ? null : layoutService.getLayoutForLocale(locale);
        String layoutVersion = (layout == null || layout.templateCode() == null)
            ? null : Integer.toHexString(layout.templateCode().hashCode());
        if (cacheService == null) {
            return renderFresh(locale, slug, normalized, site, itemSlug, layout, deviceContext).html();
        }
        String key = CacheKeyGenerator.pageHtml(locale, slug, site, normalized, itemSlug, layoutVersion);
        String negKey = CacheKeyGenerator.negativePage(key);
        if (cacheService.get(negKey) != null) return null; // 缺失页 negative cache 命中 → 直接 404
        String cached = cacheService.get(key);
        if (cached != null) return cached;
        RenderOutcome outcome = renderFresh(locale, slug, normalized, site, itemSlug, layout, deviceContext);
        if (outcome.html() == null) {
            // 页面不存在 → 写短 TTL negative marker，防频繁 miss 打 Strapi。
            cacheService.put(negKey, "missing", negativeTtlSeconds);
            return null;
        }
        // 降级渲染（数据源失败 → 空区块）不写缓存：Strapi 部分故障恢复后，空区块会残留整个 TTL（300s）。
        // 全量故障不受影响（getPage 抛异常 → 500，无缓存）——此处分支只防"部分失败"窗口。
        if (!outcome.degraded()) {
            cacheService.put(key, outcome.html());
        }
        return outcome.html();
    }

    /**
     * 预览渲染：跳过 HTML/negative 缓存读写（MCP site_preview_page 用），其余逻辑同 render。
     * 页面不存在返回 null。
     */
    public String renderPreview(String locale, String slug, Map<String, String> queryParams,
                                String site, String itemSlug) {
        return renderPreview(locale, slug, queryParams, site, itemSlug, null, null);
    }

    /**
     * 预览渲染 + §6.4 覆盖：dataSourceOverrides 按 symbol 覆盖 DataSource 结果，contextObject 注入
     * variables（模拟 FromVariable 当前对象）。均为 null 时与旧 renderPreview 完全一致（跳过缓存）。
     * 页面不存在返回 null。
     */
    public String renderPreview(String locale, String slug, Map<String, String> queryParams,
                                String site, String itemSlug,
                                Map<String, Object> dataSourceOverrides, Map<String, Object> contextObject) {
        Map<String, String> normalized = normalizeParams(queryParams);
        PageLayout layout = (layoutService == null) ? null : layoutService.getLayoutForLocale(locale);
        return renderFresh(locale, slug, normalized, site, itemSlug, layout, null,
            dataSourceOverrides, contextObject).html();
    }

    private static Map<String, String> normalizeParams(Map<String, String> queryParams) {
        if (queryParams == null || queryParams.isEmpty()) return Map.of();
        return queryParams.entrySet().stream()
            .filter(e -> e.getValue() != null && !e.getValue().isEmpty())
            .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    /** 无缓存渲染：getPage → dataSources → getUiComponents → TemplateEngine.render。degraded=true 表示至少一个数据源降级（不写缓存）。 */
    private RenderOutcome renderFresh(String locale, String slug, Map<String, String> queryParams, String site) {
        return renderFresh(locale, slug, queryParams, site, null, null, null);
    }

    /** renderFresh 详情页版：itemSlug 注入 variables["slug"] 供 FromSlug SINGLE_OBJECT 解析。 */
    private RenderOutcome renderFresh(String locale, String slug, Map<String, String> queryParams, String site,
                                      String itemSlug) {
        return renderFresh(locale, slug, queryParams, site, itemSlug, null, null);
    }

    /** renderFresh 整页布局版：layout 非空时把页面内容块注入布局 <Page/> 槽位；否则直出内容块。 */
    private RenderOutcome renderFresh(String locale, String slug, Map<String, String> queryParams, String site,
                                      String itemSlug, PageLayout layout) {
        return renderFresh(locale, slug, queryParams, site, itemSlug, layout, null);
    }

    /** renderFresh 设备上下文版：deviceContext 注入 Liquid 供模板体验分支（§17.2 ③）。null → 桌面默认。 */
    private RenderOutcome renderFresh(String locale, String slug, Map<String, String> queryParams, String site,
                                      String itemSlug, PageLayout layout, Map<String, Object> deviceContext) {
        return renderFresh(locale, slug, queryParams, site, itemSlug, layout, deviceContext, null, null);
    }

    /** renderFresh 预览覆盖版：dataSourceOverrides §6.4 按 symbol 覆盖数据源结果；contextObject 注入 variables。 */
    private RenderOutcome renderFresh(String locale, String slug, Map<String, String> queryParams, String site,
                                      String itemSlug, PageLayout layout, Map<String, Object> deviceContext,
                                      Map<String, Object> dataSourceOverrides, Map<String, Object> contextObject) {
        Page page = dataService.getPage(locale, slug);
        if (page == null) return new RenderOutcome(null, false);

        // 图片出图配置（§18.2 D21）：默认 local（走引擎 /img/）；site-config 开启 OSS 时改 OSS 直出。
        ImgConfig renderImgConfig = ImgConfig.local();

        Map<String, Object> variables = new HashMap<>(page.variables());
        // §6.4 contextObject 注入：模拟 FromVariable 当前对象（如 { product: { Category: "fittings" } }），
        // 使 FROM_VARIABLE 数据源 filter 的 ${product.Category} 可解析。null → 不注入（行为不变）。
        if (contextObject != null) {
            variables.putAll(contextObject);
        }
        // 设备上下文注入：模板可用 {% if device.isMobile %} 做体验分支。无 deviceContext → 桌面默认
        // （测试/预览/爬虫安全，保证任何渲染 device 变量都存在）。
        variables.put("device", deviceContext != null ? deviceContext : DeviceService.desktopContext());
        // FromSlug 详情页：把 URL 末段 itemSlug 注入 renderContext，DataSourceExecutor 的 ${slug} 解析用。
        // 同时注入 "id"（legacy ApiMappingUrl 用 ${id} 而非 ${slug}，如
        // /api/products?populate=*&filters[documentId][$eq]=${id}）。additive：Example ${slug} 行为不变。
        if (itemSlug != null && !itemSlug.isEmpty()) {
            variables.put("slug", itemSlug);
            variables.put("id", itemSlug);
        }

        // site-config 注入：brandName / defaultLocale 顶层 + siteConfig 用 Map（liqp 对 Java record
        // 的 brandName() 访问器不按 bean getter 解析，直接放 record 会让 {{ siteConfig.brandName }} 取不到值；
        // 用 Map 保证 Liquid 嵌套访问可靠——与数据源返回 Map 的现有模式一致）。
        // 注意：不用 Map.of 装 domain/seoTitle——真实 Strapi 可能返回 null，Map.of 拒绝 null 值会 NPE。
        if (siteConfigService != null) {
            SiteConfiguration cfg = siteConfigService.getSiteConfig(site);
            if (cfg != null) {
                variables.put("brandName", cfg.brandName());
                variables.put("defaultLocale", cfg.defaultLocale());
                Map<String, Object> siteConfigMap = new HashMap<>();
                siteConfigMap.put("brandName", cfg.brandName());
                siteConfigMap.put("defaultLocale", cfg.defaultLocale());
                siteConfigMap.put("domain", cfg.domain());
                siteConfigMap.put("seoTitle", cfg.seoTitle());
                variables.put("siteConfig", siteConfigMap);
                // §18.2 D21：site-config 开启 OSS（imageStorage=oss）时，本页 <picture-pic> 直出 OSS。
                renderImgConfig = cfg.imgConfig();
            }
        }

        // legacy SEO head 注入（ctx.site.SiteSEOConfig）：legacy SEOHeader 模板用 {{ctx.site.SiteSEOConfig.Title}}
        // 等变量取 head title/keywords/description，数据源为 legacy `site-configuration` 单例（非 Example 的
        // site-configs）。additive：legacy 服务为 null 或读取失败/集合不存在 → 不注入 ctx（Example 站不受影响）。
        // 字段名首字母大写对齐 旧版模板（SiteSEOConfig/Title/MetaKeywords/MetaDescription/CanonicalUrlLink）。
        if (siteConfigurationLegacyService != null) {
            Map<String, Object> seo = siteConfigurationLegacyService.getSiteSeoConfig(locale);
            if (!seo.isEmpty()) {
                Map<String, Object> siteCtx = new HashMap<>();
                siteCtx.put("SiteSEOConfig", seo);
                Map<String, Object> ctx = new HashMap<>();
                ctx.put("site", siteCtx);
                variables.put("ctx", ctx);
            }
        }

        // i18n 注入（§10/D10 pass-1）：translations 顶层 map 变量 → {{ translations.title }} / {{ t('key') }}。
        // additive：translationService 为 null 或该 locale 无翻译 → 不注入（模板行为不变）。
        if (translationService != null) {
            Map<String, Object> translations = translationService.translationsFor(locale, site);
            if (!translations.isEmpty()) {
                variables.put("translations", translations);
            }
        }

        boolean degraded = false;
        if (page.dataSources() != null) {
            for (DataSource ds : page.dataSources()) {
                String symbol = ds.referenceIdentitySymbol();
                if (symbol == null || symbol.isEmpty()) continue; // 无符号不执行
                Object data;
                // §6.4 dataSourceOverrides：命中 symbol → 用覆盖值替换 DataSource 执行结果（DataSource 编辑预览）。
                boolean overridden = dataSourceOverrides != null && dataSourceOverrides.containsKey(symbol);
                try {
                    if (overridden) {
                        data = applyOverride(ds, dataSourceOverrides.get(symbol), locale, site, variables, queryParams);
                    } else {
                        data = executor.execute(ds, locale, site, variables, queryParams);
                    }
                } catch (StrapiQueryException e) {
                    // 逐数据源降级：Strapi 挂/超时 → 绑定空集合，让 Liquid 模板降级为空区块而非整页 500。
                    LOG.error("DataSource failed for collection {} on page {}/{}", ds.collectionName(), locale, slug, e);
                    degraded = true; // 降级渲染 → 不写 HTML 缓存（避免 Strapi 恢复后残留空区块）
                    data = ds.sourceType() == SourceType.SINGLE_OBJECT ? Map.of() : List.of();
                } catch (IllegalArgumentException e) {
                    // 配置错误（未知集合/非法操作符等）→ 降级空区块 + 日志（设计 §6.3：绝不整页 500）。
                    LOG.error("DataSource configuration error for collection {} on page {}/{}", ds.collectionName(), locale, slug, e);
                    degraded = true; // 降级渲染 → 不写缓存
                    data = ds.sourceType() == SourceType.SINGLE_OBJECT ? Map.of() : List.of();
                }
                variables.put(symbol, data);
            }
        }

        Map<String, UiComponent> components = dataService.getUiComponents(locale);
        // 先渲染页面内容块（body-fragment，Liquid 已完成）——整页布局时以字符串注入 <Page/> 槽位，
        // 不再二次 Liquid 渲染页面内容（避免双重渲染）。
        // 传 locale/site 供 TemplateEngine 渲染自定义表单（<custom-form> 标签 → 表单 HTML），
        // 并传 imgConfig（§18.2 D21：site-config 开启 OSS 时 <picture-pic> 直出 OSS x-oss-process）。
        String pageContent = templateEngine.render(page.pageTemplateCode(), components, variables, locale, site,
            renderImgConfig).html();
        // 整页布局：执行布局数据源（合并进 variables 供布局组件引用）→ renderDocument 全文档替换 → 注入内容块。
        if (layout != null && layout.templateCode() != null) {
            if (layout.dataSources() != null) {
                for (DataSource ds : layout.dataSources()) {
                    String symbol = ds.referenceIdentitySymbol();
                    if (symbol == null || symbol.isEmpty()) continue;
                    try {
                        variables.put(symbol, executor.execute(ds, locale, site, variables, queryParams));
                    } catch (StrapiQueryException e) {
                        LOG.error("Layout DataSource failed for collection {} on {}/{}", ds.collectionName(), locale, slug, e);
                        degraded = true; // 布局数据源降级 → 不写缓存
                        variables.put(symbol, ds.sourceType() == SourceType.SINGLE_OBJECT ? Map.of() : List.of());
                    } catch (IllegalArgumentException e) {
                        LOG.error("Layout DataSource configuration error for collection {} on {}/{}", ds.collectionName(), locale, slug, e);
                        degraded = true; // 布局数据源配置错误 → 降级不缓存（设计 §6.3：绝不整页 500）
                        variables.put(symbol, ds.sourceType() == SourceType.SINGLE_OBJECT ? Map.of() : List.of());
                    }
                }
            }
            String layoutHtml = templateEngine.renderDocument(layout.templateCode(), components, variables, locale, site,
                renderImgConfig).html()
                .replace(TemplateEngine.PAGE_SLOT_TOKEN, pageContent);
            return new RenderOutcome(layoutHtml, degraded);
        }
        return new RenderOutcome(pageContent, degraded);
    }

    /** 渲染结果：html + 是否降级（至少一个数据源失败 → 空区块）。降级渲染不写 HTML 缓存。 */
    private record RenderOutcome(String html, boolean degraded) {}

    /**
     * §6.4 应用 dataSourceOverrides 覆盖：给定 DataSource 的 symbol 已在 overrides 中，产出覆盖值。
     * override 值可为：DataSourceOverride（controller/MCP 已解析）、含 "mode" 的 descriptor map、
     * 或任意字面值（直接作为变量值）。覆盖期间若底层取数失败（pick/latest/random）抛 StrapiQueryException，
     * 由调用方 try 统一降级为空集合。
     */
    private Object applyOverride(DataSource ds, Object override, String locale, String site,
                                 Map<String, Object> variables, Map<String, String> queryParams) {
        DataSourceOverride ov;
        if (override instanceof DataSourceOverride dso) {
            ov = dso;
        } else if (override instanceof Map<?, ?> m) {
            Map<String, Object> map = new HashMap<>();
            m.forEach((k, v) -> map.put(String.valueOf(k), v));
            if (!map.containsKey("mode")) {
                return map; // 无 mode → 整个 map 作为字面变量值
            }
            ov = DataSourceOverride.fromMap(map);
        } else {
            return override; // 非 map → 字面变量值
        }
        String mode = ov.mode();
        if (mode == null || "value".equals(mode)) {
            return ov.value();
        }
        if ("pick".equals(mode)) {
            return pickFromResult(ds, ov.documentId(), locale, site, variables, queryParams);
        }
        int limit = ov.limit() == null ? 1 : ov.limit();
        if ("latest".equals(mode)) {
            return sliceFromResult(ds, limit, false, locale, site, variables, queryParams);
        }
        if ("random".equals(mode)) {
            return sliceFromResult(ds, limit, true, locale, site, variables, queryParams);
        }
        throw new IllegalArgumentException("Unknown dataSourceOverrides mode: " + mode);
    }

    /** pick 模式：全量执行后挑 documentId 匹配条目（COLLECTION 返回单元素 List，未命中空 List）。 */
    private Object pickFromResult(DataSource ds, String documentId, String locale, String site,
                                  Map<String, Object> variables, Map<String, String> queryParams) {
        Object full = executor.execute(ds, locale, site, variables, queryParams);
        if (!(full instanceof List<?> list)) return full; // SINGLE_OBJECT → 原样
        if (documentId != null) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> m && documentId.equals(m.get("documentId"))) {
                    return List.of(item);
                }
            }
        }
        return List.of();
    }

    /** latest/random 模式切片：全量执行后取前 limit 条（latest）或随机抽 limit 条（random）。 */
    private Object sliceFromResult(DataSource ds, int limit, boolean random, String locale, String site,
                                   Map<String, Object> variables, Map<String, String> queryParams) {
        Object full = executor.execute(ds, locale, site, variables, queryParams);
        if (!(full instanceof List<?> list)) return full; // SINGLE_OBJECT → 原样
        List<?> work = new ArrayList<>(list);
        if (random) Collections.shuffle(work);
        int n = Math.min(limit, work.size());
        return work.subList(0, n);
    }
}
