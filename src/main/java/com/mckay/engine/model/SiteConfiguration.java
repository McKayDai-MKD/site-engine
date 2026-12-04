package com.mckay.engine.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;
import java.util.Map;

/**
 * 站点配置（设计 §5.7 系统参数§）：site-config 集合。字段对齐设计：品牌/域名/语言/SEO 默认。
 * 组件名对齐 Strapi 集合字段：共享模式下 site-config 按 {@code site} 字段过滤（§5.7），
 * 故记录用 {@code site}（不是 siteId）。忽略 Strapi 元数据字段（id/documentId/createdAt/…）。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SiteConfiguration(
    String site,
    String defaultLocale,
    List<String> supportedLocales,
    String brandName,
    String domain,
    String seoTitle,
    Map<String, Object> translations,
    String plan,
    String expiresAt,
    String imageStorage,
    String ossDomain,
    String ossProcess) {

    /** 缺省回退：集合空/读取失败时返回默认单语言配置（无翻译表，本地图片存储）。 */
    public static SiteConfiguration defaults(String site) {
        return new SiteConfiguration(site, "en", List.of("en"), "Example", "", "", Map.of(),
            "standard", null, "local", null, null);
    }

    /** 图片出图配置（§18.2 D20/D21）：local 走引擎 /img/，oss 走 OSS x-oss-process。 */
    public ImgConfig imgConfig() {
        return new ImgConfig(imageStorage, ossDomain, ossProcess);
    }
}
