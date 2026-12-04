package com.mckay.engine.service;

import io.micronaut.http.HttpRequest;
import jakarta.inject.Singleton;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 服务端设备识别（§17.2 ③ 多端适配可选分支）。
 * 从 HttpRequest 检测设备类型，返回 Liquid 模板可用的 device context：
 * {@code device = { isMobile, isTablet, isDesktop, viewportClass }}。
 *
 * 识别优先级：Client Hints（Sec-CH-UA-Mobile）→ UA 兜底。
 * 断点语义：PC≥1024 / 平板 768-1023 / 手机&lt;768（viewportClass 与 CSS 断点一致）。
 *
 * 红线：device 分支只做体验差异（导航/布局/交互），不得改内容（cloaking）。
 */
@Singleton
public class DeviceService {

    /** 从请求检测设备上下文。无标头/空 → 桌面默认（测试、预览、爬虫安全）。 */
    public Map<String, Object> detect(HttpRequest<?> request) {
        // 1) Client Hints 优先：Sec-CH-UA-Mobile == "?1" → 移动端；"?0" → 桌面。
        String clientHintMobile = request.getHeaders().get("Sec-CH-UA-Mobile");
        if ("?1".equals(clientHintMobile)) {
            return context(true, false, false);
        }
        if ("?0".equals(clientHintMobile)) {
            return context(false, false, true);
        }

        // 2) UA 兜底。空 UA → 桌面默认。
        String ua = request.getHeaders().get("User-Agent");
        if (ua == null || ua.isBlank()) {
            return desktopContext();
        }
        String uaLower = ua.toLowerCase(Locale.ROOT);
        // 移动端：iPhone / 含 "Mobile" 标记 / Android 且含 Mobile（Android 平板无 Mobile 标记 → 平板）。
        boolean mobileToken = uaLower.contains("iphone") || uaLower.contains("mobile")
            || (uaLower.contains("android") && uaLower.contains("mobile"));
        if (mobileToken) {
            return context(true, false, false);
        }
        // 平板：iPad / "tablet" / Android 无 Mobile 标记。
        boolean tabletToken = uaLower.contains("ipad") || uaLower.contains("tablet")
            || uaLower.contains("android");
        if (tabletToken) {
            return context(false, true, false);
        }
        return context(false, false, true);
    }

    /** 桌面默认上下文（无设备信息时注入，保证模板始终有 device 变量）。 */
    public static Map<String, Object> desktopContext() {
        return context(false, false, true);
    }

    private static Map<String, Object> context(boolean isMobile, boolean isTablet, boolean isDesktop) {
        Map<String, Object> ctx = new LinkedHashMap<>();
        ctx.put("isMobile", isMobile);
        ctx.put("isTablet", isTablet);
        ctx.put("isDesktop", isDesktop);
        ctx.put("viewportClass", isMobile ? "is-mobile" : (isTablet ? "is-tablet" : "is-desktop"));
        return Map.copyOf(ctx);
    }
}