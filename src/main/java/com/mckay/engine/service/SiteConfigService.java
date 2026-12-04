package com.mckay.engine.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mckay.engine.cache.CacheService;
import com.mckay.engine.datasource.QueryEncoding;
import com.mckay.engine.datasource.StrapiClient;
import com.mckay.engine.model.SiteConfiguration;
import com.mckay.engine.section.Section;
import com.mckay.engine.section.SectionRegistry;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 站点配置读取（§5.3 configRead / SYSTEM §）：读 site-config → 缓存 → 缺省回退。 */
@Singleton
public class SiteConfigService {
    private static final Logger LOG = LoggerFactory.getLogger(SiteConfigService.class);
    private final StrapiClient client;
    private final SectionRegistry sections;
    private final CacheService cache;
    private final ObjectMapper mapper;

    public SiteConfigService(StrapiClient client, SectionRegistry sections, CacheService cache, ObjectMapper mapper) {
        this.client = client;
        this.sections = sections;
        this.cache = cache;
        this.mapper = mapper;
    }

    /** 取站点配置；site 为空用 "default"。带缓存。 */
    public SiteConfiguration getSiteConfig(String site) {
        String keySite = (site == null || site.isEmpty()) ? "default" : site;
        return cache.tryGetValue("site-config:" + keySite,
            () -> fetch(keySite), new TypeReference<SiteConfiguration>() {});
    }

    /** 列出全部站点配置（§19 站点注册表数据源）：读 site-config 全量 → 站点档案列表。 */
    public java.util.List<SiteConfiguration> listSiteConfigs() {
        if (!sections.is("site-config", Section.SYSTEM)) {
            throw new IllegalArgumentException("site-config must be SYSTEM section, got: "
                + sections.sectionOf("site-config"));
        }
        String query = "/api/site-configs";
        try {
            JsonNode root = mapper.readTree(client.get(query));
            JsonNode data = root.path("data");
            if (data == null || !data.isArray()) {
                return java.util.List.of();
            }
            java.util.List<SiteConfiguration> list = new java.util.ArrayList<>();
            for (JsonNode node : data) {
                list.add(mapper.convertValue(node, SiteConfiguration.class));
            }
            return list;
        } catch (Exception e) {
            LOG.warn("site-config list read failed: {}", e.toString());
            return java.util.List.of();
        }
    }

    private SiteConfiguration fetch(String site) {
        if (!sections.is("site-config", Section.SYSTEM)) {
            throw new IllegalArgumentException("site-config must be SYSTEM section, got: "
                + sections.sectionOf("site-config"));
        }
        String query = "/api/site-configs?filters[site][$eq]=" + QueryEncoding.encode(site);
        try {
            JsonNode root = mapper.readTree(client.get(query));
            JsonNode data = root.path("data");
            if (data == null || data.isEmpty() || !data.isArray()) {
                return SiteConfiguration.defaults(site);
            }
            return mapper.convertValue(data.get(0), SiteConfiguration.class);
        } catch (Exception e) {
            LOG.warn("site-config read failed for {}: {}", site, e.toString());
            return SiteConfiguration.defaults(site);
        }
    }
}
