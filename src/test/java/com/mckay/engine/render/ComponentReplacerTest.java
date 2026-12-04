package com.mckay.engine.render;

import com.mckay.engine.model.UiComponent;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class ComponentReplacerTest {
    private final LiquidProcessor liquid = new LiquidProcessor();

    private ComponentReplacer replacer(Map<String, String> comps) {
        var uiComps = comps.entrySet().stream().collect(Collectors.toMap(
            Map.Entry::getKey, e -> new UiComponent(e.getKey(), e.getValue())));
        return new ComponentReplacer(uiComps, liquid, Map.of());
    }

    @Test void replacesComponentAndUsesAttributeAsVariable() {
        var r = replacer(Map.of("product-list", "<div class=\"grid\">{{ category }}</div>"));
        Document doc = Jsoup.parse("<product-list category=\"fittings\"></product-list>");
        r.replace(doc.body());
        String out = doc.body().outerHtml();
        assertTrue(out.contains("class=\"grid\""));
        assertTrue(out.contains("fittings"));
        assertFalse(out.contains("product-list"));
    }

    @Test void substitutesContentSlotWithChildren() {
        var r = replacer(Map.of("card", "<section>{content}<h3>{{ title }}</h3></section>"));
        Document doc = Jsoup.parse("<card><b>child</b></card>");
        doc.outputSettings().prettyPrint(false); // 禁用 pretty-print，断言精确标签序列
        r.replace(doc.body());
        String out = doc.body().outerHtml();
        assertTrue(out.contains("<section><b>child</b><h3></h3></section>"));
    }

    @Test void replacesNestedComponentsRecursively() {
        var r = replacer(Map.of(
            "outer", "<div><inner-comp></inner-comp></div>",
            "inner-comp", "<span>inner</span>"));
        Document doc = Jsoup.parse("<outer></outer>");
        r.replace(doc.body());
        assertTrue(doc.body().outerHtml().contains("<span>inner</span>"));
    }

    @Test void matchesComponentCaseInsensitively() {
        var r = replacer(Map.of("product-list", "<b>ok</b>"));
        // jsoup 会把 <ProductList> 归一为 productlist（无连字符），与 key "product-list" 永不相等；
        // 改用 <PRODUCT-LIST>（归一为 product-list）才能测试大小写不敏感匹配本身
        Document doc = Jsoup.parse("<PRODUCT-LIST></PRODUCT-LIST>");
        r.replace(doc.body());
        assertTrue(doc.body().outerHtml().contains("<b>ok</b>"));
    }

    @Test void leavesUnknownTagsAsIs() {
        var r = replacer(Map.of("product-list", "<b>ok</b>"));
        Document doc = Jsoup.parse("<custom-widget>keep me</custom-widget>");
        r.replace(doc.body());
        assertTrue(doc.body().outerHtml().contains("custom-widget"));
    }

    @Test void componentDefaultVariablesInjected() {
        var uiComps = Map.of("widget",
            new UiComponent("widget", "<p>{{ label }}</p>",
                java.util.List.of(new com.mckay.engine.model.Variable("label", "default"))));
        ComponentReplacer r = new ComponentReplacer(uiComps, liquid, Map.of());
        Document doc = Jsoup.parse("<widget></widget>");
        r.replace(doc.body());
        assertTrue(doc.body().outerHtml().contains("<p>default</p>"));
    }

    @Test void pageGlobalVariablesOverrideComponentDefaults() {
        // 同名 key 在 defaults 和 globals 都有、无 attr 时，globals 胜出（优先级 attrs > globals > defaults）
        var uiComps = Map.of("widget",
            new UiComponent("widget", "<p>{{ label }}</p>",
                java.util.List.of(new com.mckay.engine.model.Variable("label", "default"))));
        ComponentReplacer r = new ComponentReplacer(uiComps, liquid, Map.of("label", "page"));
        Document doc = Jsoup.parse("<widget></widget>");
        r.replace(doc.body());
        assertTrue(doc.body().outerHtml().contains("<p>page</p>"));
    }

    @Test void nullValuesInVariableMapsAreTolerated() {
        // components / globalVariables 含 null 值不抛异常（Map.copyOf 遇 null 值会 NPE）
        var uiComps = new HashMap<String, UiComponent>();
        uiComps.put("widget", new UiComponent("widget", "<p>{{ title }}</p>"));
        uiComps.put("unused-null-component", null); // 组件注册表 null 值：构造容忍、未被页面引用

        var globals = new HashMap<String, Object>();
        globals.put("title", null); // 页面变量带 null（Strapi 可空字段）

        ComponentReplacer r = new ComponentReplacer(uiComps, liquid, globals);
        Document doc = Jsoup.parse("<widget></widget>");
        r.replace(doc.body()); // 不抛异常
        String out = doc.body().outerHtml();
        assertFalse(out.contains("null")); // liqp 把 null 渲染为空，而非字面 "null"
        assertTrue(out.contains("<p>"));
    }
}
