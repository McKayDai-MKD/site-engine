package com.mckay.engine.service;

import com.mckay.engine.model.SiteConfiguration;

import java.util.Map;

/**
 * 翻译服务（i18n §10/D10 pass-1，最小实现）：从 site-config 的 {@code translations} JSON 字段解析
 * 按 locale 的 key→text 翻译表，注入 Liquid 渲染变量（顶层 {@code translations} map + {@code t} filter）。
 *
 * 设计取舍：pass-1 不做多 locale 路由/语言包，仅"配置参数化 + key 查找"。translations 结构支持两种形态：
 *  - 扁平：{@code {"greeting":"Hello", ...}} → translationsFor 直接返回；
 *  - 嵌套：{@code {"en":{...},"zh":{...}}} → translationsFor(locale) 返回该 locale 子 map（无→空）。
 * 全量多语言路由 / 语言包管理延后（见 §10 后续 Plan）。
 */
public class TranslationService {
    private final SiteConfigService siteConfigService; // null = 不注入（测试/无 site-config）

    public TranslationService(SiteConfigService siteConfigService) {
        this.siteConfigService = siteConfigService;
    }

    /** 取指定 locale 的翻译表；无配置/无该 locale → 空 map（不变更，additive）。 */
    public Map<String, Object> translationsFor(String locale, String site) {
        if (siteConfigService == null) return Map.of();
        SiteConfiguration cfg = siteConfigService.getSiteConfig(site);
        if (cfg == null || cfg.translations() == null) return Map.of();
        Map<String, Object> translations = cfg.translations();
        // 嵌套按 locale 形态：translations 本身含 locale 键且值为 map → 取该 locale 子表。
        if (locale != null) {
            Object localized = translations.get(locale);
            if (localized instanceof Map) {
                @SuppressWarnings("unchecked")
                Map<String, Object> sub = (Map<String, Object>) localized;
                return sub;
            }
        }
        return translations;
    }

    /** Java 侧翻译查找（§10 增强）：translate(locale, site, key)。按 locale 表取 key 的文本；
     *  缺该 locale 表 / 缺 key / 无配置 → 返回 key 本身（fail-soft，不抛错）。 */
    public String translate(String locale, String site, String key) {
        if (key == null) return null;
        Map<String, Object> table = translationsFor(locale, site);
        if (table == null) return key;
        Object value = table.get(key);
        return value == null ? key : value.toString();
    }

    /** 便捷重载：site 缺省为空串（单站点/无 site-config 场景）。 */
    public String translate(String locale, String key) {
        return translate(locale, "", key);
    }
}