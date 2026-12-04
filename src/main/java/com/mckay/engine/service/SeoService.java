package com.mckay.engine.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mckay.engine.model.SiteConfiguration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * SEO/GEO/GDO 营销模块（设计 §7.2）结构化数据与索引生成：
 * <ul>
 *   <li>{@link #organizationJsonLd()} — Schema.org Organization（从 site-config：brandName/domain/seoTitle）</li>
 *   <li>{@link #llmsTxt()} — 站点对 AI 的摘要 + 关键页面索引</li>
 *   <li>{@link #sitemapUrlset(List)} — sitemap.xml 的 urlset（多语言 + hreflang 备用）</li>
 * </ul>
 * 注入方式：由 EngineBeans @Bean seoService() 提供（勿加 @Singleton，否则与 @Bean 冲突双候选）。
 */
public class SeoService {
    private static final Logger LOG = LoggerFactory.getLogger(SeoService.class);
    static final String LD_JSON_OPEN = "<script type=\"application/ld+json\">";
    static final String LD_JSON_CLOSE = "</script>";
    private static final String SITEMAP_NS = "http://www.sitemaps.org/schemas/sitemap/0.9";
    private static final String XHTML_NS = "http://www.w3.org/1999/xhtml";

    private final SiteConfigService siteConfigService;
    private final PageSlugService pageSlugService;
    private final String baseUrl;
    private final String site;
    private final ObjectMapper mapper;

    public SeoService(SiteConfigService siteConfigService, PageSlugService pageSlugService,
                      String baseUrl, String site, ObjectMapper mapper) {
        this.siteConfigService = siteConfigService;
        this.pageSlugService = pageSlugService;
        this.baseUrl = trimTrailingSlash(baseUrl);
        this.site = site;
        this.mapper = mapper;
    }

    /** Schema.org Organization 结构化数据 <script> 块。从 site-config 取 brandName/domain/seoTitle。 */
    public String organizationJsonLd() {
        return organizationJsonLd(site);
    }

    /** llms.txt：站点对 AI 的摘要 + 关键页面索引（设计 §7.2）。 */
    public String llmsTxt() {
        return llmsTxt(site);
    }

    /** 生成完整 sitemap.xml：拉取已发布页面 + 组装 urlset。 */
    public String sitemapXml() {
        return sitemapXml(site);
    }

    /** 引擎对外 baseUrl（robots.txt 的 Sitemap 绝对 URL 用）。 */
    public String baseUrl() {
        return this.baseUrl;
    }

    /** Schema.org Organization 结构化数据 <script> 块（按请求 site）。从 site-config 取 brandName/domain/seoTitle。 */
    public String organizationJsonLd(String site) {
        SiteConfiguration cfg = siteConfigService.getSiteConfig(site);
        String name = blankFallback(cfg.brandName(), "Example");
        String url = siteBaseUrl(site);
        Map<String, Object> ld = new LinkedHashMap<>();
        ld.put("@context", "https://schema.org");
        ld.put("@type", "Organization");
        ld.put("name", name);
        ld.put("url", url);
        if (cfg.seoTitle() != null && !cfg.seoTitle().isBlank()) {
            ld.put("description", cfg.seoTitle());
        }
        return LD_JSON_OPEN + toJson(ld, cfg) + LD_JSON_CLOSE;
    }

    /** llms.txt：站点对 AI 的摘要 + 关键页面索引（按请求 site, 设计 §7.2）。 */
    public String llmsTxt(String site) {
        SiteConfiguration cfg = siteConfigService.getSiteConfig(site);
        String base = siteBaseUrl(site);
        StringBuilder sb = new StringBuilder();
        sb.append("# ").append(blankFallback(cfg.brandName(), "Example")).append("\n\n");
        if (cfg.seoTitle() != null && !cfg.seoTitle().isBlank()) {
            sb.append(cfg.seoTitle()).append("\n\n");
        }
        sb.append("## Key Pages\n\n");
        for (PageSlugService.PageRef p : pageSlugService.listPublishedPages(site)) {
            sb.append("- [").append(p.slug()).append("](").append(pageUrl(p.slug(), p.locale(), base)).append(")\n");
        }
        return sb.toString();
    }

    /** 生成完整 sitemap.xml：拉取已发布页面 + 组装 urlset（按请求 site）。 */
    public String sitemapXml(String site) {
        return sitemapUrlset(pageSlugService.listPublishedPages(site), siteBaseUrl(site));
    }

    /** 生成 sitemap urlset XML（单站/静态 baseUrl 重载）：委托给带 base 的重载。 */
    public String sitemapUrlset(List<PageSlugService.PageRef> pages) {
        return sitemapUrlset(pages, this.baseUrl);
    }

    /** 生成 sitemap urlset XML：每个 slug 分组，跨语言输出 xhtml:hreflang 备用 + x-default。 */
    public String sitemapUrlset(List<PageSlugService.PageRef> pages, String base) {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<urlset xmlns=\"").append(SITEMAP_NS).append("\"")
          .append(" xmlns:xhtml=\"").append(XHTML_NS).append("\">\n");
        // 按 slug 分组，收集各语言变体 → 生成 hreflang 备用锚点
        Map<String, List<PageSlugService.PageRef>> bySlug = new LinkedHashMap<>();
        for (PageSlugService.PageRef p : pages) {
            bySlug.computeIfAbsent(p.slug(), k -> new ArrayList<>()).add(p);
        }
        for (List<PageSlugService.PageRef> variant : bySlug.values()) {
            for (PageSlugService.PageRef p : variant) {
                sb.append("  <url>\n");
                sb.append("    <loc>").append(escape(pageUrl(p.slug(), p.locale(), base))).append("</loc>\n");
                if (p.updatedAt() != null && !p.updatedAt().isBlank()) {
                    sb.append("    <lastmod>").append(escape(lastmod(p.updatedAt()))).append("</lastmod>\n");
                }
                // xhtml:hreflang 备用指向该 slug 的全部语言变体
                for (PageSlugService.PageRef v : variant) {
                    String hl = (v.locale() == null || v.locale().isBlank()) ? "x-default" : v.locale();
                    sb.append("    <xhtml:link rel=\"alternate\" hreflang=\"").append(escape(hl))
                      .append("\" href=\"").append(escape(pageUrl(v.slug(), v.locale(), base))).append("\"/>\n");
                }
                sb.append("  </url>\n");
            }
        }
        sb.append("</urlset>\n");
        return sb.toString();
    }

    /** 页面绝对 URL：{base}/{locale}/{slug}；locale 缺省用 base 前缀（不拼 locale）。 */
    private String pageUrl(String slug, String locale, String base) {
        if (locale == null || locale.isBlank()) {
            return base + "/" + slug;
        }
        return base + "/" + locale + "/" + slug;
    }

    /** updatedAt ISO 时间戳 → 日期（lastmod 规范用 YYYY-MM-DD）。 */
    private String lastmod(String updatedAt) {
        int split = updatedAt.indexOf('T');
        return split > 0 ? updatedAt.substring(0, split) : updatedAt;
    }

    private String toJson(Object obj, SiteConfiguration cfg) {
        try {
            return mapper.writeValueAsString(obj);
        } catch (JsonProcessingException e) {
            LOG.warn("org JSON-LD serialize failed, falling back: {}", e.toString());
            return "{}";
        }
    }

    private static String blankFallback(String v, String fallback) {
        return (v == null || v.isBlank()) ? fallback : v;
    }

    /** 站点对外基址：优先 site-config.domain（归一化 scheme + 去尾斜杠），空则回退引擎 baseUrl。
     *  多租户下 sitemap/llms/JSON-LD 必须用站点真实域名，否则会输出 localhost/内网 IP（go-live P0-3）。 */
    private String siteBaseUrl(String site) {
        SiteConfiguration cfg = siteConfigService.getSiteConfig(site);
        String domain = cfg == null ? null : cfg.domain();
        if (domain == null || domain.isBlank()) return this.baseUrl;
        return ensureScheme(trimTrailingSlash(domain));
    }

    /** 无 scheme 的裸域名（如 seed 存的 example.com）归一化为 https:// 前缀；已带 scheme 原样返回。 */
    private static String ensureScheme(String url) {
        if (url.contains("://")) return url;
        return "https://" + url;
    }

    /** XML 特殊字符转义（URL/值都可能含 & < > 等）。 */
    static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            .replace("\"", "&quot;").replace("'", "&apos;");
    }

    private static String trimTrailingSlash(String s) {
        if (s == null) return "";
        return s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
    }
}