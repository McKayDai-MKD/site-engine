package com.mckay.engine.render;

import com.mckay.engine.model.RenderResult;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Liquid 标签内的 HTML 实体/裸比较符不被 jsoup 序列化破坏（legacy products 页 500 根因）。
 *
 * <p>背景：jsoup 序列化（{@code doc.body().html()}）会把文本/Liquid 标签内的裸 {@code >} {@code <} {@code &}
 * 转义为 {@code &gt;}/{@code &lt;}/{@code &amp;}。liqp 解析 {@code {% if page &gt; 1 %}} 这类被转义后的
 * Liquid 标签时，lexer 遇 {@code &} 报 {@code token recognition error} → 页面 500。
 * 引擎须保证 Liquid 标签内容（含裸比较符/诚实 {@code &}）逐字原样交给 liqp，不被 jsoup 破坏。</p>
 */
class TemplateEngineLiquidEntityTest {
    private final TemplateEngine engine = new TemplateEngine();

    @Test void rendersLiquidComparisonWithGtOperatorNotEscaped() {
        // legacy products 分页真实场景：{% if page > 1 %}（裸 > 比较符在 Liquid 标签内）
        String pageTemplate = "<div>{% if page > 1 %}<a href=\"/x\">PREV</a>{% endif %}</div>";
        RenderResult result = engine.render(pageTemplate, Map.of(), Map.of("page", 2));
        String html = result.html();
        assertTrue(html.contains("<a href=\"/x\">PREV</a>"),
            "page>1 时为 true → 应渲染 PREV 链接，实际: " + html);
    }

    @Test void rendersLiquidComparisonWithLtOperatorNotEscaped() {
        String pageTemplate = "<div>{% if page < pageCount %}<a href=\"/next\">NEXT</a>{% endif %}</div>";
        RenderResult result = engine.render(pageTemplate, Map.of(), Map.of("page", 1, "pageCount", 5));
        String html = result.html();
        assertTrue(html.contains("<a href=\"/next\">NEXT</a>"),
            "page<pageCount → 应渲染 NEXT 链接，实际: " + html);
    }

    @Test void rendersAmpersandInLiquidOutputUntouched() {
        // 诚实 &（非实体）作为 URL query 分隔符，在 HTML 属性里应被正确转义为 &amp;（浏览器解读回 &）。
        // Liquid 标签【内部】的 & 才需保护（见 rendersLiquidComparisonWith*）；标签【外部】文本/属性的 & 交给
        // jsoup 正常转义 &amp;——这是正确 HTML 行为，浏览器 URL 解析为 &page=。
        String pageTemplate = "<a href=\"{{ baseUrl }}&page={{ page }}\">P{{ page }}</a>";
        RenderResult result = engine.render(pageTemplate, Map.of(),
            Map.of("baseUrl", "/cn/products?category=X", "page", 2));
        String html = result.html();
        assertTrue(html.contains("/cn/products?category=X&amp;page=2"),
            "诚实 & 在属性里应转义为 &amp;（浏览器解读回 &），实际: " + html);
        assertTrue(html.contains(">P2</a>"), "page 变量应解析，实际: " + html);
    }

    @Test void rendersNbspEntityPreserved() {
        // 纯文本 &nbsp; 应保留（jsoup 正常行为，回归保护）
        String pageTemplate = "<p>a&nbsp;b</p>";
        RenderResult result = engine.render(pageTemplate, Map.of(), Map.of());
        assertTrue(result.html().contains("a&nbsp;b"), "文本 &nbsp; 应保留，实际: " + result.html());
    }

    @Test void rendersFullPaginationLoopEndToEnd() {
        // 综合：for 循环 + 比较符 + & 分页链接（legacy products 分页完整形态）
        String pageTemplate = "<div>{% for p in pages %}"
            + "{% if p > 1 %}<a href=\"{{ baseUrl }}&page={{ p }}\">P{{ p }}</a>{% endif %}"
            + "{% endfor %}</div>";
        RenderResult result = engine.render(pageTemplate, Map.of(),
            Map.of("baseUrl", "/en/products", "pages", List.of(1, 2, 3)));
        String html = result.html();
        assertTrue(html.contains("/en/products&amp;page=2"), ">1 的 page 应渲染（& 属性内转义 &amp;），实际: " + html);
        assertTrue(html.contains("/en/products&amp;page=3"), ">1 的 page 应渲染，实际: " + html);
        assertFalse(html.contains("P1"), "page=1 不满足 p>1 → 不渲染，实际: " + html);
        assertFalse(html.contains("&gt;"), "Liquid 比较符不应被转义，实际: " + html);
    }

    @Test void renderDocumentPreservesLiquidComparison() {
        // 整页布局（renderDocument）：<head>/<body> 的 Liquid 比较符也不被 jsoup 破坏
        String layout = "<html><head><title>X</title></head><body>"
            + "{% if page > 1 %}<span>prev</span>{% endif %}<Page/></body></html>";
        RenderResult result = engine.renderDocument(layout, Map.of(), Map.of("page", 2));
        String html = result.html();
        assertTrue(html.contains("<span>prev</span>"),
            "renderDocument 也应保留 Liquid 比较符，实际: " + html);
    }
}