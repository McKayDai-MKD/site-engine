package com.mckay.engine.model;

/** 站点注册表档案（设计 §19 AI 路由表）：站点名 → 语言/品牌/域名/SEO 默认。 */
public record SiteProfile(
    String site,
    String defaultLocale,
    java.util.List<String> supportedLocales,
    String brandName,
    String domain,
    String seoTitle,
    String baseUrl) {}