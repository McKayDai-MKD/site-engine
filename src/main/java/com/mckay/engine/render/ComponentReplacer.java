package com.mckay.engine.render;

import com.mckay.engine.model.UiComponent;
import com.mckay.engine.model.Variable;
import org.jsoup.nodes.Attribute;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 在 jsoup DOM 上替换自定义组件标签。
 * 语义（参照 mk-service UIComponentReplacerVisitor）：
 *  - 组件标签属性 → Liquid 变量（jsoup 已小写属性名）
 *  - 组件模板先 Liquid 渲染（global + defaultVariables + 属性）
 *  - {content} 槽位注入元素原始子内容
 *  - 递归替换（组件模板里可再嵌组件），最深优先、循环到稳定
 */
public class ComponentReplacer {
    private static final int MAX_DEPTH = 10;

    private final Map<String, UiComponent> components; // key: lowercase componentId
    private final LiquidProcessor liquidProcessor;
    private final Map<String, Object> globalVariables;

    public ComponentReplacer(Map<String, UiComponent> components, LiquidProcessor liquidProcessor,
                             Map<String, Object> globalVariables) {
        Map<String, UiComponent> normalized = new HashMap<>();
        // new HashMap<> 防御性拷贝（允许 null 值，Map.copyOf 遇 null 值会 NPE）+ 小写归一化：
        // 不持有调用者传入 map 的引用，避免调用方后续改动引发跨线程数据竞争
        new HashMap<>(components).forEach((k, v) -> normalized.put(k.toLowerCase(), v));
        this.components = normalized;
        this.liquidProcessor = liquidProcessor;
        this.globalVariables = globalVariables == null ? Map.of() : new HashMap<>(globalVariables);
    }

    public void replace(Element root) {
        for (int i = 0; i < MAX_DEPTH; i++) {
            List<Element> matches = new ArrayList<>();
            root.select("*").forEach(el -> {
                if (components.containsKey(el.tagName().toLowerCase())) matches.add(el);
            });
            if (matches.isEmpty()) return;
            Collections.reverse(matches); // 最深优先
            boolean changed = false;
            for (Element el : matches) {
                if (!el.hasParent()) continue; // 已在父替换中被移除
                replaceElement(el);
                changed = true;
            }
            if (!changed) return;
        }
    }

    private void replaceElement(Element el) {
        UiComponent comp = components.get(el.tagName().toLowerCase());
        // 变量优先级：attrs > globals > defaults（与 mk-service ElementNode.replaceComponent 对齐）
        Map<String, Object> localVars = new HashMap<>();
        if (comp.defaultVariables() != null) {
            for (Variable v : comp.defaultVariables()) localVars.put(v.propertyName(), v.propertyValue());
        }
        localVars.putAll(globalVariables);
        for (Attribute a : el.attributes()) localVars.put(a.getKey().toLowerCase(), a.getValue());

        String rendered = liquidProcessor.render(comp.templateCode(), localVars);
        if (rendered.contains("{content}")) {
            StringBuilder content = new StringBuilder();
            for (Node child : el.childNodes()) content.append(child.outerHtml());
            rendered = rendered.replace("{content}", content.toString());
        }
        el.before(rendered);
        el.remove();
    }
}
