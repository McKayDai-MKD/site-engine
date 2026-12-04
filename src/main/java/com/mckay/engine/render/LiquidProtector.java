package com.mckay.engine.render;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Liquid 标签保护：jsoup 序列化前把 Liquid 标签（{@code {% ... %}} / {@code {{ ... }}}）替换为
 * 不含 {@code <>&} 的占位符 token，序列化后再还原。
 *
 * <p><b>为什么需要：</b>{@code TemplateEngine} 用 jsoup 解析模板（DOM 组件替换/结构调整），再
 * {@code doc.body().html()} 序列化后交给 liqp 渲染。jsoup 序列化会把文本内的裸 {@code >} {@code <} {@code &}
 * 转义为 HTML 实体（{@code &gt;} {@code &lt;} {@code &amp;}）。若 Liquid 标签内含裸比较符（如 旧版模板
 * {@code {% if page > 1 %}}）或诚实 {@code &}（分页链接 {@code {{baseUrl}}&page=}），转义后 liqp 解析
 * {@code {% if page &gt; 1 %}} 报 {@code token recognition error at '&'} → 页面 500。</p>
 *
 * <p><b>方案：</b>jsoup 只该处理 HTML 结构，不该碰 Liquid 标签内部字符。故在 jsoup 解析前把 Liquid 标签
 * 替换为占位符（不含特殊字符，jsoup 不转义），组件替换等 DOM 操作对占位符透明，序列化后还原为原 Liquid
 * 标签，再交给 liqp。占位符 token 形如 {@code @@Example_LQ_<n>@@}（n 从 0 递增）。</p>
 */
public class LiquidProtector {
    /** 匹配 Liquid 标签：{% ... %} 或 {{ ... }}（非贪婪，跨行）。 */
    private static final Pattern LIQUID_TAG = Pattern.compile("\\{\\{[\\s\\S]*?\\}\\}|\\{%[\\s\\S]*?%\\}");
    private static final String PREFIX = "@@Example_LQ_";
    private static final String SUFFIX = "@@";

    /** 提取的 Liquid 标签原文（按占位符序号）。 */
    private final List<String> tags = new ArrayList<>();

    /** 把模板中所有 Liquid 标签替换为占位符。返回含占位符的字符串。 */
    public String protect(String template) {
        tags.clear();
        Matcher m = LIQUID_TAG.matcher(template);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            int idx = tags.size(); // 0-based 序号，与 restore 的 tags.get(idx) 对齐
            tags.add(m.group());
            m.appendReplacement(sb, Matcher.quoteReplacement(PREFIX + idx + SUFFIX));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /** 匹配单个占位符 token：@@Example_LQ_<n>@@（n 为序号）。完整匹配，避免 @@Example_LQ_1@@ 被 @@Example_LQ_10@@ 前缀误配。 */
    private static final Pattern PLACEHOLDER = Pattern.compile(Pattern.quote(PREFIX) + "(\\d+)" + Pattern.quote(SUFFIX));

    /** 把占位符还原为原 Liquid 标签。用单个 Matcher 遍历，按序号回查 tags，避免逆序 replace 的序号错位。 */
    public String restore(String protectedStr) {
        Matcher m = PLACEHOLDER.matcher(protectedStr);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            int idx = Integer.parseInt(m.group(1));
            String replacement = idx >= 0 && idx < tags.size() ? tags.get(idx) : m.group();
            m.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /** 该 protect 实例是否提取了任一 Liquid 标签。 */
    public boolean hasTags() {
        return !tags.isEmpty();
    }
}