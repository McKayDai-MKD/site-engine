package com.mckay.engine.render;

import com.mckay.engine.model.ImgConfig;
import com.mckay.engine.model.RenderResult;
import com.mckay.engine.model.UiComponent;
import com.mckay.engine.service.FormService;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import org.jsoup.nodes.Comment;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Singleton
public class TemplateEngine {
    private final HtmlTemplateParser parser = new HtmlTemplateParser();
    private final LiquidProcessor liquidProcessor = new LiquidProcessor();
    private final FormService formService; // null = 不渲染自定义表单（测试/无表单场景）

    /** 整页布局的 <Page/> 槽位占位 token：renderDocument 把 <page> 元素替换为含此 token 的注释，
     * 序列化后 PageRenderer 用 String.replace 把页面内容块注入该位置。 */
    public static final String PAGE_SLOT_TOKEN = "<!--__Example_PAGE_SLOT__-->";

    /** 便捷构造：无 FormService（不渲染自定义表单）。保留现有测试语义。 */
    public TemplateEngine() {
        this(null);
    }

    /** @Inject 构造：注入 FormService 后，<custom-form documentId=...> 标签被渲染为表单 HTML。 */
    @Inject
    public TemplateEngine(@Nullable FormService formService) {
        this.formService = formService;
    }

    /** 渲染页面内容块（body 片段，不含 <html>/<head>/<body> 包装）。无 locale → 不渲染自定义表单。 */
    public RenderResult render(String pageTemplate, Map<String, UiComponent> components,
                               Map<String, Object> variables) {
        return render(pageTemplate, components, variables, null, null, ImgConfig.local());
    }

    /** 渲染页面内容块 + 自定义表单替换（locale 非空时 <custom-form> 经 FormService 渲染）。 */
    public RenderResult render(String pageTemplate, Map<String, UiComponent> components,
                               Map<String, Object> variables, String locale, String site) {
        return render(pageTemplate, components, variables, locale, site, ImgConfig.local());
    }

    /** 渲染页面内容块 + 自定义表单替换 + 图片出图配置（§18.2 D21：OSS 模式直出 OSS x-oss-process）。 */
    public RenderResult render(String pageTemplate, Map<String, UiComponent> components,
                               Map<String, Object> variables, String locale, String site,
                               ImgConfig imgConfig) {
        // Liquid 标签保护：jsoup 序列化会把 Liquid 标签内的裸 > < & 转义为实体，破坏 liqp 语法（500 错误的根因）。
        // 解析前 protect → jsoup DOM 操作/序列化对占位符透明 → 序列化后 restore，再交给 liqp。
        LiquidProtector protector = new LiquidProtector();
        Document doc = parser.parse(protector.protect(pageTemplate));
        new ComponentReplacer(components, liquidProcessor, variables).replace(doc.body());
        replaceCustomForms(doc, locale, site);
        replacePicturePics(doc, imgConfig);
        String serialized = doc.body().html(); // 不含 <body> 包装
        String finalHtml = liquidProcessor.render(protector.restore(serialized), variables);
        return new RenderResult(finalHtml);
    }

    /**
     * 整页布局渲染（两阶段渲染后半程）：把完整 HTML 骨架（含 <html>/<head>/<body>）渲染为文档。
     * 与 body-fragment {@link #render} 不同：
     *  - 组件替换作用于整份文档（head + body）
     *  - <Page/> 槽位被替换为 {@link #PAGE_SLOT_TOKEN} 注释（jsoup 小写化 <Page/>→<page>），
     *    供 PageRenderer 把页面内容块注入。
     */
    public RenderResult renderDocument(String layoutTemplate, Map<String, UiComponent> components,
                                       Map<String, Object> variables) {
        return renderDocument(layoutTemplate, components, variables, null, null, ImgConfig.local());
    }

    /** 整页布局渲染 + 自定义表单替换（locale 非空时 <custom-form> 经 FormService 渲染）。 */
    public RenderResult renderDocument(String layoutTemplate, Map<String, UiComponent> components,
                                       Map<String, Object> variables, String locale, String site) {
        return renderDocument(layoutTemplate, components, variables, locale, site, ImgConfig.local());
    }

    /** 整页布局渲染 + 自定义表单替换 + 图片出图配置（OSS 模式直出 OSS x-oss-process）。 */
    public RenderResult renderDocument(String layoutTemplate, Map<String, UiComponent> components,
                                       Map<String, Object> variables, String locale, String site,
                                       ImgConfig imgConfig) {
        // Liquid 标签保护：同 {@link #render}——jsoup 序列化前 protect，序列化后 restore。
        LiquidProtector protector = new LiquidProtector();
        Document doc = parser.parse(protector.protect(layoutTemplate));
        // 预留 <Page/> 槽位：每个 <page> 元素替换为含 PAGE_SLOT_TOKEN 的注释（jsoup 小写标签名）。
        // 注释节点文本为 __Example_PAGE_SLOT__，jsoup 序列化时自动包成 <!--__Example_PAGE_SLOT__-->。
        for (Element el : doc.select("page")) {
            el.replaceWith(new Comment("__Example_PAGE_SLOT__"));
        }
        new ComponentReplacer(components, liquidProcessor, variables).replace(doc);
        replaceCustomForms(doc, locale, site);
        replacePicturePics(doc, imgConfig);
        String serialized = doc.outerHtml(); // 完整文档（含 <html> 包装）
        String finalHtml = liquidProcessor.render(protector.restore(serialized), variables);
        return new RenderResult(finalHtml);
    }

    /** 把每个 <custom-form documentId=...> 替换为 FormService.renderHtml 渲染的表单 HTML。
     * formService 为 null 或 locale 为空 → 跳过（保持原标签）。表单缺失/失败 → 保留标签（不丢内容）。 */
    /** 把每个 <picture-pic> 标签重写为响应式 <picture>（§18.3）：webp <source> + 懒加载 img。
     * <p>出图方式由 {@link ImgConfig} 决定：
     * <ul>
     *   <li><b>local</b>（默认）→ img/webp 指向本地 on-the-fly <code>/img/</code> 端点（ImgService 派生）。</li>
     *   <li><b>oss</b>（自有站走 CDN）→ 直出 OSS 域名 + <code>x-oss-process</code>，引擎 <code>/img/</code> 省掉
     *       （§18.2 "若自有站走 OSS：可直接用 OSS 图片处理，引擎 /img/ 省掉——site-config 开关"）。</li>
     * </ul>
     * source/alt/width(s) 属性可含 Liquid（{{ product.Cover }}），保留给后续 liquidProcessor 解析。
     * 无 source → 移除标签（不留空 picture）。 */
    private void replacePicturePics(Document doc, ImgConfig imgConfig) {
        boolean oss = imgConfig != null && imgConfig.ossEnabled();
        for (Element el : doc.select("picture-pic")) {
            String src = el.attr("source");
            if (src == null || src.isBlank()) {
                el.remove();
                continue;
            }
            String alt = el.attr("alt");
            String cls = el.attr("class");
            String loading = el.attr("loading");
            String lazy = loading.isBlank() ? "lazy" : loading;

            int mainWidth = mainWidth(el.attr("width"), el.attr("widths"));
            String srcset = buildSrcset(src, el.attr("widths"), imgConfig);

            // webp <source>：本地走 /img/?f=webp；OSS 走 x-oss-process .../format,webp。sizes 用主宽度近似。
            StringBuilder source = new StringBuilder();
            source.append("<source type=\"image/webp\"");
            source.append(" srcset=\"").append(webpSrc(src, mainWidth, oss, imgConfig)).append("\"");
            source.append(" sizes=\"(max-width: ").append(mainWidth).append("px) 100vw, ")
                .append(mainWidth).append("px\"/>");

            StringBuilder img = new StringBuilder();
            img.append("<img src=\"").append(imgSrc(src, mainWidth, oss, imgConfig)).append("\"");
            if (!srcset.isEmpty()) {
                img.append(" srcset=\"").append(srcset).append("\"");
            }
            img.append(" alt=\"").append(alt).append("\"");
            img.append(" loading=\"").append(lazy).append("\"");
            img.append(" width=\"").append(mainWidth).append("\"/>");

            StringBuilder pic = new StringBuilder("<picture");
            if (!cls.isBlank()) {
                pic.append(" class=\"").append(cls).append("\"");
            }
            pic.append(">").append(source).append(img).append("</picture>");
            el.replaceWith(new org.jsoup.nodes.DataNode(pic.toString())); // 原样字符串注入，保 Liquid
        }
    }

    /** 主宽度：width 属性优先；无 → widths 里最大；再无 → 默认 960。 */
    private int mainWidth(String widthAttr, String widthsAttr) {
        int w = parseInt(widthAttr);
        if (w > 0) return w;
        List<Integer> widths = parseWidths(widthsAttr);
        return widths.isEmpty() ? 960 : widths.get(widths.size() - 1);
    }

    /** 由 widths="[320,640,...]" 生成 srcset 变体：" /img/{src}?w=320 320w, ..."（OSS 时为 x-oss-process 变体）。空 → ""。 */
    private String buildSrcset(String src, String widthsAttr, ImgConfig imgConfig) {
        boolean oss = imgConfig != null && imgConfig.ossEnabled();
        List<Integer> widths = parseWidths(widthsAttr);
        if (widths.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (int w : widths) {
            if (sb.length() > 0) sb.append(", ");
            if (oss) {
                sb.append(ossUrl(src, w, null, imgConfig)).append(" ").append(w).append("w");
            } else {
                sb.append("/img/").append(src).append("?w=").append(w).append(" ").append(w).append("w");
            }
        }
        return sb.toString();
    }

    /** <img src>：local → /img/{src}?w=; OSS → {ossDomain}/{src}?x-oss-process=image/resize,w_{w}。 */
    private String imgSrc(String src, int width, boolean oss, ImgConfig imgConfig) {
        return oss ? ossUrl(src, width, null, imgConfig) : "/img/" + src + "?w=" + width;
    }

    /** <source webp src>：local → /img/{src}?f=webp&w=; OSS → {ossDomain}/{src}?x-oss-process=...,format,webp。 */
    private String webpSrc(String src, int width, boolean oss, ImgConfig imgConfig) {
        return oss ? ossUrl(src, width, "webp", imgConfig) : "/img/" + src + "?f=webp&w=" + width;
    }

    /** 拼接 OSS URL：{ossDomain}/{src}?x-oss-process={process}。
     * <ul>
     *   <li>io进程自定义模板：含 {w}（{f} 可选，仅存在时替换格式）。</li>
     *   <li>默认：{@code image/resize,w_{w}}，format 非空时追加 {@code /format,{format}}。</li>
     * </ul> */
    private String ossUrl(String src, int width, String format, ImgConfig imgConfig) {
        String base = imgConfig.ossDomain();
        if (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        String process;
        String custom = imgConfig.ossProcess();
        if (custom != null && !custom.isBlank()) {
            process = custom.replace("{w}", String.valueOf(width));
            if (custom.contains("{f}")) {
                // 无显式格式（<img> 分支）用 auto：OSS 按客户端能力回 WebP，符合 §18.5 WebP 默认红线。
                String f = (format == null || format.isBlank()) ? "auto" : format;
                process = process.replace("{f}", f);
            }
        } else {
            process = "image/resize,w_" + width;
            if (format != null && !format.isBlank()) {
                process += "/format," + format;
            }
        }
        String sep = src.startsWith("/") ? "" : "/";
        return base + sep + src + "?x-oss-process=" + process;
    }

    /** 解析 widths="[320,640,960]" → [320,640,960]。非法/空 → 空列表。 */
    private List<Integer> parseWidths(String widthsAttr) {
        List<Integer> out = new ArrayList<>();
        if (widthsAttr == null || widthsAttr.isBlank()) return out;
        String[] parts = widthsAttr.replace("[", "").replace("]", "").split(",");
        for (String p : parts) {
            int w = parseInt(p);
            if (w > 0) out.add(w);
        }
        return out;
    }

    private int parseInt(String s) {
        if (s == null || s.isBlank()) return -1;
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private void replaceCustomForms(Document doc, @Nullable String locale, @Nullable String site) {
        if (formService == null || locale == null) return;
        for (Element el : doc.select("custom-form")) {
            String documentId = el.attr("documentId");
            if (documentId == null || documentId.isBlank()) continue;
            com.mckay.engine.model.CustomForm form = formService.getForm(documentId, site);
            if (form == null) continue; // 表单不可用 → 保留占位标签
            String html = formService.renderHtml(form, locale);
            el.before(html);
            el.remove();
        }
    }
}
