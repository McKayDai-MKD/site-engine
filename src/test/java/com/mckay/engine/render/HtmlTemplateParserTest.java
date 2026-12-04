package com.mckay.engine.render;

import org.jsoup.nodes.Document;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class HtmlTemplateParserTest {
    private final HtmlTemplateParser parser = new HtmlTemplateParser();

    @Test void parsesCustomTagWithAttributes() {
        Document doc = parser.parse("<product-list category=\"fittings\" limit=\"12\"></product-list>");
        var el = doc.selectFirst("product-list");
        assertNotNull(el);
        assertEquals("fittings", el.attr("category"));
        assertEquals("12", el.attr("limit"));
    }

    @Test void parsesSelfClosingComponent() {
        Document doc = parser.parse("<news-list locale=\"en\" />");
        var el = doc.selectFirst("news-list");
        assertNotNull(el);
        assertEquals(0, el.childNodeSize());
    }

    @Test void preservesLiquidInTextAndAttributes() {
        String html = "<title>{{ seo.Title }}</title><input value=\"{{ query }}\">";
        String out = parser.parse(html).outerHtml();
        assertTrue(out.contains("{{ seo.Title }}"));
        assertTrue(out.contains("value=\"{{ query }}\""));
    }

    @Test void doesNotThrowOnMalformedHtml() {
        // jsoup 容错（相比 ANTLR 严格模式）：未闭合标签不抛异常
        assertDoesNotThrow(() -> parser.parse("<p>unclosed {% endfor %}"));
    }

    @Test void lowercasesTagNames() {
        Document doc = parser.parse("<ProductList X=\"1\"></ProductList>");
        assertNotNull(doc.selectFirst("productlist"));
    }
}
