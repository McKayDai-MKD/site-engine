package com.mckay.engine.util;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CacheKeyGeneratorTest {

    @Test
    void includesLocaleSlugSite() {
        String key = CacheKeyGenerator.pageHtml("en", "home", "myk-site", Map.of());
        assertEquals("html:en:home:site=myk-site", key);
    }

    @Test
    void omitsSiteWhenNull() {
        assertEquals("html:en:home", CacheKeyGenerator.pageHtml("en", "home", null, Map.of()));
    }

    @Test
    void queryParamsSortedAndEncoded() {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("b", "x y");
        params.put("a", "1");
        String key = CacheKeyGenerator.pageHtml("en", "home", null, params);
        assertTrue(key.contains(":a=1&b=x%20y"), "参数按 key 排序 + URL 编码，实际: " + key);
    }

    @Test
    void differentParamsDifferentKeys() {
        String k1 = CacheKeyGenerator.pageHtml("en", "home", null, Map.of("category", "fittings"));
        String k2 = CacheKeyGenerator.pageHtml("en", "home", null, Map.of("category", "hoses"));
        assertNotEquals(k1, k2);
    }

    @Test
    void emptyAndNullValuesOmitted() {
        // 空/空串值不参与 key：与无参数等价（配合 PageRenderer.render 的 normalize 保证 key 与渲染输入 1:1）
        assertEquals("html:en:home",
            CacheKeyGenerator.pageHtml("en", "home", null, Map.of("category", "")));
        assertEquals("html:en:home",
            CacheKeyGenerator.pageHtml("en", "home", null, new java.util.HashMap<String, String>() {{
                put("category", null);
            }}));
        // 全空参数与无参数 key 相同 → 避免 ?category= 与 {} 互相污染缓存
        assertEquals(CacheKeyGenerator.pageHtml("en", "home", null, Map.of()),
            CacheKeyGenerator.pageHtml("en", "home", null, Map.of("category", "")));
    }

    @Test
    void pageHtmlIncludesItemSlugForDetailPages() {
        // 详情页缓存 key 含 itemSlug，避免不同详情条目互相污染缓存。
        String withoutItem = CacheKeyGenerator.pageHtml("en", "detail", null, Map.of());
        String withItem = CacheKeyGenerator.pageHtml("en", "detail", null, Map.of(), "DOC123");
        assertNotEquals(withoutItem, withItem, "详情页 itemSlug 应区分缓存 key");
        assertTrue(withItem.contains(":item=DOC123"), "缓存 key 应含 item=, 实际: " + withItem);
    }

    @Test
    void itemSlugOmittedWhenBlank() {
        // itemSlug 空/null → 与无详情页 key 相同（列表页不受影响）。
        assertEquals(CacheKeyGenerator.pageHtml("en", "home", null, Map.of()),
            CacheKeyGenerator.pageHtml("en", "home", null, Map.of(), null));
        assertEquals(CacheKeyGenerator.pageHtml("en", "home", null, Map.of()),
            CacheKeyGenerator.pageHtml("en", "home", null, Map.of(), ""));
    }

    @Test
    void negativePageIsDistinctFromHtmlKey() {
        // negative cache key 独立前缀（neg:），不污染正常 HTML 缓存 key。
        String htmlKey = CacheKeyGenerator.pageHtml("en", "nope", null, Map.of());
        String negKey = CacheKeyGenerator.negativePage(htmlKey);
        assertNotEquals(htmlKey, negKey, "negative key 必须区别于 HTML key");
        assertTrue(negKey.startsWith("neg:"), "negative key 应有 neg: 前缀");
        assertTrue(negKey.contains(htmlKey.substring("html:".length())),
            "negative key 应包含原始 HTML key 的 slug 部分以便定位");
    }

    @Test
    void layoutVersionAppendedToCacheKey() {
        // 布局 templateCode 变化 → layoutVersion 不同 → 缓存 key 不同，避免旧布局 HTML 残留。
        String base = CacheKeyGenerator.pageHtml("en", "home", null, Map.of());
        String withLayout = CacheKeyGenerator.pageHtml("en", "home", null, Map.of(), null, "abc123");
        assertNotEquals(base, withLayout, "layoutVersion 非空应区分缓存 key");
        assertTrue(withLayout.contains(":lo=abc123"), "layoutVersion 应含 :lo=, 实际: " + withLayout);
    }

    @Test
    void layoutVersionOmittedWhenNull() {
        // layoutVersion null → 与无布局 key 相同（无布局页面走原缓存）。
        assertEquals(CacheKeyGenerator.pageHtml("en", "home", null, Map.of()),
            CacheKeyGenerator.pageHtml("en", "home", null, Map.of(), null, null));
    }

    @Test
    void layoutVersionCombinesWithItemSlug() {
        // 详情页 + 布局：key 同时含 :item= 与 :lo=。
        String key = CacheKeyGenerator.pageHtml("en", "detail", null, Map.of(), "DETAILID", "abc");
        assertTrue(key.contains(":item=DETAILID"), "应含 item, 实际: " + key);
        assertTrue(key.contains(":lo=abc"), "应含 lo, 实际: " + key);
    }
}
