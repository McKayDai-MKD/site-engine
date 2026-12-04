package com.mckay.engine.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mckay.engine.cache.CacheService;
import com.mckay.engine.datasource.QueryEncoding;
import com.mckay.engine.datasource.StrapiClient;
import com.mckay.engine.datasource.StructuredDataSourceParser;
import com.mckay.engine.model.PageLayout;
import com.mckay.engine.section.Section;
import com.mckay.engine.section.SectionRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

/**
 * 整页布局读取（page-layout 集合，TEMPLATE 段）：按 locale 选取布局（exact-locale > default > 首条 > null）。
 * 与 SectionRegistryService 同模式：低层 StrapiClient 直接读，缓存 + 失败降级兜底。
 * 注入方式：由 EngineBeans @Bean layoutService() 提供（勿加 @Singleton，否则与 @Bean 冲突双候选）。
 */
public class LayoutService {
    private static final Logger LOG = LoggerFactory.getLogger(LayoutService.class);
    static final String CACHE_KEY = "page-layouts";
    static final String QUERY = "/api/page-layouts?pagination[pageSize]=100";
    /** 整页骨架的 <page/> 内容槽位（渲染时由 PageRenderer 替换为页面内容块）。 */
    static final String PAGE_SLOT = "<page/>";

    /** 取整页布局；无 page-layout（legacy 模式：集合缺失/为空）→ 回退从 ui-components 组装骨架。 */
    public PageLayout getLayoutForLocale(String locale) {
        List<PageLayout> all = cache.tryGetValue(CACHE_KEY, this::load, new TypeReference<List<PageLayout>>() {});
        PageLayout layout = select(locale, all);
        if (layout != null) return layout;
        return assembleFromUiComponents(locale);
    }

    private final StrapiClient client;
    private final SectionRegistry sections;
    private final CacheService cache;
    private final ObjectMapper mapper;
    private final StructuredDataSourceParser dataSourceParser = new StructuredDataSourceParser();

    public LayoutService(StrapiClient client, SectionRegistry sections, CacheService cache, ObjectMapper mapper) {
        this.client = client;
        this.sections = sections;
        this.cache = cache;
        this.mapper = mapper;
    }

    /** 选取：exact locale 匹配 → 第一条 default:true → 首条 → null。 */
    private PageLayout select(String locale, List<PageLayout> all) {
        if (all == null || all.isEmpty()) return null;
        // 1) exact locale 匹配（locale 非空且相等）
        if (locale != null && !locale.isEmpty()) {
            for (PageLayout l : all) {
                if (locale.equals(l.locale())) return l;
            }
        }
        // 2) 第一条 default:true
        for (PageLayout l : all) {
            if (l.isDefault()) return l;
        }
        // 3) 首条
        return all.get(0);
    }

    // ---- ui-components 回退（legacy 模式：无 page-layout 集合）----
    // legacy 真实站没有 page-layout 集合，整页布局由 ui-components（SiteHeader/SiteFooter/SEOHeader 等）
    // 组合。此处把 page-layout 缺失/为空时，从 ui-components 按名字惯例挑选 SEO/Header/Footer 组件，
    // 组装成完整整页骨架（<html><head>[SEO]</head><body>[Header]<Page/>[Footer]</body></html>）。
    // 骨架用自定义标签占位，渲染时由 PageRenderer 的 renderDocument → ComponentReplacer 按 components
    // map 解析成对应组件模板（<seo-header/>→SEOHeader 等）。无匹配组件 → null（内容块直出，行为不变）。

    /** 挑选按名字惯例命名的组件 id（大小写不敏感）：SEO 取含 "seo" 者；Header 取含 "header" 且不含 "seo" 者；
     * Footer 取含 "footer" 者。兼容 legacy 的 "SiteHeader"（大写）与引擎的 "site-header"（小写）两种命名惯例。 */
    private String pickBy(List<String> ids, String keyword, boolean excludeSeo) {
        String kw = keyword.toLowerCase(); // id 已小化，keyword 需同步小化才匹配
        for (String id : ids) {
            String lower = id.toLowerCase();
            if (!lower.contains(kw)) continue;
            if (excludeSeo && lower.contains("seo")) continue;
            return id;
        }
        return null;
    }

    /** 读指定 locale 的 ui-components（仅取组件 id 列表）；读取失败 → 空列表（回退静默放弃）。
     * 字段兼读 "ComponentID"（legacy/mk 大写）与 "componentId"（引擎小写）两种命名。 */
    private List<String> uiComponentIds(String locale) {
        String q = "/api/ui-components?locale=" + QueryEncoding.encode(locale);
        try {
            JsonNode root = mapper.readTree(client.get(q));
            JsonNode data = root.path("data");
            List<String> ids = new ArrayList<>();
            if (data != null && data.isArray()) {
                for (JsonNode n : data) {
                    String id = textAny(n, "ComponentID", "componentId");
                    if (id != null && !id.isEmpty()) ids.add(id);
                }
            }
            return ids;
        } catch (Exception e) {
            LOG.warn("ui-components read failed, skip layout fallback: {}", e.toString());
            return List.of();
        }
    }

    /** 取 node 多候选字段首个非空值（legacy "ComponentID" / 引擎 "componentId" 双命名兼容）。 */
    private static String textAny(JsonNode node, String... fields) {
        if (node == null) return null;
        for (String f : fields) {
            JsonNode v = node.get(f);
            if (v != null && !v.isNull()) return v.asText();
        }
        return null;
    }

    /** 从 ui-components 组装整页骨架布局；无任何可用组件 → null（内容块直出）。 */
    private PageLayout assembleFromUiComponents(String locale) {
        List<String> ids = uiComponentIds(locale);
        if (ids.isEmpty()) return null;
        String seo = pickBy(ids, "SEO", false);
        String header = pickBy(ids, "Header", true); // 排除 SEOHeader —— 那是 head SEO，不是 body header
        String footer = pickBy(ids, "Footer", false);
        if (seo == null && header == null && footer == null) return null;
        StringBuilder sb = new StringBuilder("<html><head>");
        if (seo != null) sb.append('<').append(seo.toLowerCase()).append("/>");
        sb.append("</head><body>");
        if (header != null) sb.append('<').append(header.toLowerCase()).append("/>");
        sb.append(PAGE_SLOT);
        if (footer != null) sb.append('<').append(footer.toLowerCase()).append("/>");
        sb.append("</body></html>");
        return new PageLayout(null, "ui-components:" + locale, locale, true, sb.toString(), List.of());
    }

    /** 从 Strapi 拉 layout 列表；分区 gate 违规抛 IllegalArgumentException（配置错误 fail-closed），
     * 其余（HTTP 失败/解析失败）降级空列表（boot/render 永不抛）。 */
    private List<PageLayout> load() {
        if (!sections.is("page-layout", Section.TEMPLATE)) {
            throw new IllegalArgumentException("page-layout must be TEMPLATE section, got: "
                + sections.sectionOf("page-layout"));
        }
        try {
            JsonNode root = mapper.readTree(client.get(QUERY));
            JsonNode data = root.path("data");
            if (data == null || !data.isArray()) {
                LOG.warn("page-layout: unexpected payload shape, returning empty");
                return List.of();
            }
            List<PageLayout> layouts = new ArrayList<>();
            for (JsonNode row : data) {
                layouts.add(parseRow(row));
            }
            return layouts;
        } catch (Exception e) {
            LOG.warn("page-layout read failed, returning empty: {}", e.toString());
            return List.of();
        }
    }

    /** 解析单行 page-layout → PageLayout；dataSources 用 StructuredDataSourceParser 复用结构化解析。 */
    private PageLayout parseRow(JsonNode row) {
        List<com.mckay.engine.datasource.DataSource> dataSources = new ArrayList<>();
        JsonNode dsArr = row.path("dataSources");
        if (dsArr.isArray()) {
            for (JsonNode ds : dsArr) {
                try {
                    dataSources.add(dataSourceParser.parse(ds));
                } catch (IllegalArgumentException e) {
                    LOG.warn("page-layout: skip invalid dataSource {}: {}", text(row, "name"), e.toString());
                }
            }
        }
        return new PageLayout(
            text(row, "documentId"),
            text(row, "name"),
            text(row, "locale"),
            bool(row, "default"),
            text(row, "templateCode"),
            dataSources);
    }

    private String text(JsonNode node, String field) {
        if (node == null) return null;
        JsonNode v = node.get(field);
        return v == null || v.isNull() ? null : v.asText();
    }

    private boolean bool(JsonNode node, String field) {
        if (node == null) return false;
        JsonNode v = node.get(field);
        return v != null && v.asBoolean();
    }
}