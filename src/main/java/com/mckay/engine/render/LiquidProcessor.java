package com.mckay.engine.render;

import jakarta.inject.Singleton;
import liqp.Template;
import liqp.TemplateContext;
import liqp.TemplateParser;
import liqp.filters.Filter;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Liquid 渲染处理器。
 *
 * 线程安全说明：liqp 0.9.2.3 的 {@link Template#render(Map)} 不是线程安全的——每次调用都会写入
 * Template 的非 final 实例字段 {@code this.templateContext}。因此解析缓存必须按线程隔离，
 * 使用 {@link ThreadLocal} 让每个线程各自缓存自己的 Template 实例：无共享、无锁、保留解析缓存收益。
 *
 * i18n（§10/D10 pass-1）：注册自定义 {@code t} filter——从渲染变量的顶层 {@code translations} map
 * 按 key 查找翻译；未找到 → 原样返回 key（additive，不改变无翻译模板行为）。translations 由
 * {@link com.mckay.engine.service.TranslationService} 注入（见 PageRenderer）。
 */
@Singleton
public class LiquidProcessor {
    /** 带自定义 {@code t} filter 的 parser：无状态（filter 每次从渲染 context 现查 translations），可跨线程共享。 */
    private static final TemplateParser PARSER = new TemplateParser.Builder()
        .withFilter(new Filter("t") {
            @Override
            public Object apply(Object value, TemplateContext context, Object... params) {
                if (value == null) return null;
                Map<String, Object> variables = context.getVariables();
                Object translations = variables == null ? null : variables.get("translations");
                if (translations instanceof Map) {
                    Object translated = ((Map<?, ?>) translations).get(value.toString());
                    if (translated != null) return translated;
                }
                return value; // 未翻译 → 原样返回 key
            }
        })
        .build();

    private final ThreadLocal<Map<String, Template>> cache =
        ThreadLocal.withInitial(ConcurrentHashMap::new);

    public String render(String sourceCode, Map<String, Object> context) {
        Template template = cache.get().computeIfAbsent(sourceCode, PARSER::parse);
        if (context == null) context = Map.of();
        return template.render(context);
    }
}
