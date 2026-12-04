package com.mckay.engine.render;

import com.mckay.engine.model.ImgConfig;
import com.mckay.engine.model.RenderResult;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** <picture-pic> 组件（§18.3）：reserved-tag 重写为响应式 <picture> + 懒加载 img（指向 /img/ 端点）。 */
class TemplateEnginePicturePicTest {
    private final TemplateEngine engine = new TemplateEngine();

    @Test void rendersPictureWithLazyImgPointingAtImgEndpoint() {
        String pageTemplate = "<div><picture-pic source=\"product-a.jpg\" alt=\"Product A\" "
            + "width=\"960\" class=\"card-img\"></picture-pic></div>";
        RenderResult result = engine.render(pageTemplate, Map.of(), Map.of(), "en", "myk");
        String html = result.html();
        assertTrue(html.contains("<picture"), "应渲染 <picture>，实际: " + html);
        assertTrue(html.contains("card-img"), "picture 应带 class，实际: " + html);
        assertTrue(html.contains("/img/product-a.jpg?w=960"), "img src 应指向 /img/ 端点，实际: " + html);
        assertTrue(html.contains("loading=\"lazy\""), "img 应懒加载，实际: " + html);
        assertTrue(html.contains("alt=\"Product A\""), "应保留 alt，实际: " + html);
        assertFalse(html.contains("<picture-pic"), "原始标签应被替换移除，实际: " + html);
    }

    @Test void widthsGeneratesSrcsetVariants() {
        String pageTemplate = "<picture-pic source=\"hero.jpg\" alt=\"Hero\" "
            + "widths=\"[320,640,960,1280]\"></picture-pic>";
        RenderResult result = engine.render(pageTemplate, Map.of(), Map.of(), "en", "myk");
        String html = result.html();
        assertTrue(html.contains("srcset"), "widths 存在 → 应生成 srcset，实际: " + html);
        assertTrue(html.contains("/img/hero.jpg?w=320 320w"), "srcset 应含 320w 变体，实际: " + html);
        assertTrue(html.contains("/img/hero.jpg?w=1280 1280w"), "srcset 应含 1280w 变体，实际: " + html);
        assertTrue(html.contains("loading=\"lazy\""), "应懒加载，实际: " + html);
    }

    @Test void resolvesLiquidInSourceAndAltAttrs() {
        // source/alt 可含 Liquid 变量（{{ product.Cover }}）→ 最终 liquid 解析。
        String pageTemplate = "<picture-pic source=\"{{ product.Cover }}\" alt=\"{{ product.Name }}\" width=\"640\"></picture-pic>";
        Map<String, Object> variables = Map.of("product", Map.of("Cover", "photo1.jpg", "Name", "Widget"));
        RenderResult result = engine.render(pageTemplate, Map.of(), variables, "en", "myk");
        String html = result.html();
        assertTrue(html.contains("/img/photo1.jpg?w=640"), "source Liquid 应解析，实际: " + html);
        assertTrue(html.contains("alt=\"Widget\""), "alt Liquid 应解析，实际: " + html);
    }

    @Test void emitsWebpSourceBeforeImg() {
        // §18.3: <source type="image/webp" srcset="...?f=webp..."> 应置于 <img> 之前，供支持 webp 的浏览器使用。
        String pageTemplate = "<picture-pic source=\"hero.jpg\" alt=\"Hero\" width=\"960\"></picture-pic>";
        RenderResult result = engine.render(pageTemplate, Map.of(), Map.of(), "en", "myk");
        String html = result.html();
        assertTrue(html.contains("<source type=\"image/webp\""), "picture 应含 webp <source>，实际: " + html);
        assertTrue(html.contains("srcset=\"/img/hero.jpg?f=webp&w=960\""),
            "webp source 应指向 f=webp 变体，实际: " + html);
        int sourceIdx = html.indexOf("<source type=\"image/webp\"");
        int imgIdx = html.indexOf("<img");
        assertTrue(sourceIdx >= 0 && imgIdx > sourceIdx, "webp <source> 应位于 <img> 之前，实际: " + html);
        assertTrue(html.contains("loading=\"lazy\""), "img 仍应懒加载，实际: " + html);
    }

    @Test void webpSourceResolvesLiquidInSrc() {
        String pageTemplate = "<picture-pic source=\"{{ product.Cover }}\" alt=\"{{ product.Name }}\" width=\"640\"></picture-pic>";
        Map<String, Object> variables = Map.of("product", Map.of("Cover", "photo1.jpg", "Name", "Widget"));
        RenderResult result = engine.render(pageTemplate, Map.of(), variables, "en", "myk");
        String html = result.html();
        assertTrue(html.contains("srcset=\"/img/photo1.jpg?f=webp&w=640\""),
            "webp source 的 src 应解析 Liquid，实际: " + html);
    }

    @Test void renderDocumentReplacesPicturePicInWholeDoc() {
        String layout = "<html><head></head><body>"
            + "<picture-pic source=\"b.jpg\" alt=\"B\" width=\"500\"></picture-pic><Page/>"
            + "</body></html>";
        RenderResult result = engine.renderDocument(layout, Map.of(), Map.of(), "en", "myk");
        String html = result.html();
        assertTrue(html.contains("/img/b.jpg?w=500"), "renderDocument 也应替换 picture-pic，实际: " + html);
        assertFalse(html.contains("<picture-pic"), "原始标签应移除，实际: " + html);
    }

    // ---- OSS 模式（§18.2/18.4：自有站走 OSS 时 `<picture-pic>` 直出 OSS x-oss-process，引擎 /img/ 省掉） ----

    private static final ImgConfig OSS = new ImgConfig("oss", "https://img.example.com", null);

    @Test void ossModeImgUsesOssDomainAndProcess() {
        String pageTemplate = "<picture-pic source=\"product-a.jpg\" alt=\"A\" width=\"960\" class=\"card-img\"></picture-pic>";
        RenderResult result = engine.render(pageTemplate, Map.of(), Map.of(), "en", "myk", OSS);
        String html = result.html();
        assertTrue(html.contains("src=\"https://img.example.com/product-a.jpg?x-oss-process=image/resize,w_960\""),
            "OSS 模式 img src 应指向 OSS 域名 + x-oss-process，实际: " + html);
        assertTrue(html.contains("card-img"), "picture 仍应带 class，实际: " + html);
        assertFalse(html.contains("/img/"), "OSS 模式不应再走本地 /img/ 派生，实际: " + html);
    }

    @Test void ossModeWebpSourceUsesOssFormatProcess() {
        String pageTemplate = "<picture-pic source=\"hero.jpg\" alt=\"Hero\" width=\"960\"></picture-pic>";
        RenderResult result = engine.render(pageTemplate, Map.of(), Map.of(), "en", "myk", OSS);
        String html = result.html();
        assertTrue(html.contains("<source type=\"image/webp\" srcset=\"https://img.example.com/hero.jpg?x-oss-process=image/resize,w_960/format,webp\""),
            "OSS webp source 应含 format,webp 处理参数，实际: " + html);
    }

    @Test void ossModeSrcsetUsesOssPerWidth() {
        String pageTemplate = "<picture-pic source=\"hero.jpg\" alt=\"Hero\" widths=\"[320,640,1280]\"></picture-pic>";
        RenderResult result = engine.render(pageTemplate, Map.of(), Map.of(), "en", "myk", OSS);
        String html = result.html();
        assertTrue(html.contains("https://img.example.com/hero.jpg?x-oss-process=image/resize,w_320 320w"),
            "OSS srcset 应含 320w 变体，实际: " + html);
        assertTrue(html.contains("https://img.example.com/hero.jpg?x-oss-process=image/resize,w_1280 1280w"),
            "OSS srcset 应含 1280w 变体，实际: " + html);
    }

    @Test void ossModeCustomProcessTemplateUsed() {
        // 自定义 ossProcess 模板：{w}/{f} 占位符被宽度/格式替换。
        ImgConfig custom = new ImgConfig("oss", "https://cdn.myk.com", "image/resize,w_{w}/quality,q_80/format,{f}");
        String pageTemplate = "<picture-pic source=\"a.jpg\" alt=\"A\" width=\"640\"></picture-pic>";
        RenderResult result = engine.render(pageTemplate, Map.of(), Map.of(), "en", "myk", custom);
        String html = result.html();
        // <img> 无显式格式 → {f} 用 auto（OSS 按客户端回 WebP）；webp <source> → format,webp。
        assertTrue(html.contains("https://cdn.myk.com/a.jpg?x-oss-process=image/resize,w_640/quality,q_80/format,auto"),
            "自定义模板 <img> 的 {f} 应替换为 auto，实际: " + html);
        assertTrue(html.contains("format,webp"),
            "自定义模板 webp source 的 {f} 应替换为 webp，实际: " + html);
    }

    @Test void localModeStillUsesImgEndpointByDefault() {
        // 默认（未开 OSS / storage=local）→ 仍走本地 /img/ 派生，不破坏现有交付站。
        String pageTemplate = "<picture-pic source=\"a.jpg\" alt=\"A\" width=\"640\"></picture-pic>";
        RenderResult result = engine.render(pageTemplate, Map.of(), Map.of(), "en", "myk", ImgConfig.local());
        String html = result.html();
        assertTrue(html.contains("/img/a.jpg?w=640"), "local 模式应仍走 /img/ 端点，实际: " + html);
        assertFalse(html.contains("x-oss-process"), "local 模式不应出现 OSS 处理参数，实际: " + html);
    }

    @Test void renderDocumentOssModeUsesOssUrl() {
        String layout = "<html><head></head><body>"
            + "<picture-pic source=\"b.jpg\" alt=\"B\" width=\"500\"></picture-pic><Page/>"
            + "</body></html>";
        RenderResult result = engine.renderDocument(layout, Map.of(), Map.of(), "en", "myk", OSS);
        String html = result.html();
        assertTrue(html.contains("https://img.example.com/b.jpg?x-oss-process=image/resize,w_500"),
            "renderDocument OSS 模式也应直出 OSS URL，实际: " + html);
        assertFalse(html.contains("/img/"), "renderDocument OSS 模式不应走本地 /img/，实际: " + html);
    }
}