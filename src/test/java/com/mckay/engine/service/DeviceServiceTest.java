package com.mckay.engine.service;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.MutableHttpRequest;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 设备识别（§17.2 ③）：Server-side device context 注入 Liquid。Client Hints + UA 兜底。 */
class DeviceServiceTest {
    private final DeviceService service = new DeviceService();

    private Map<String, Object> detect(String clientHintMobile, String ua) {
        MutableHttpRequest<?> req = HttpRequest.GET("/en/home");
        if (clientHintMobile != null) {
            req.header("Sec-CH-UA-Mobile", clientHintMobile);
        }
        if (ua != null) {
            req.header("User-Agent", ua);
        }
        return service.detect(req);
    }

    @Test void secChUaMobileHeaderMarksMobile() {
        Map<String, Object> ctx = detect("?1", null);
        assertTrue((Boolean) ctx.get("isMobile"), "Sec-CH-UA-Mobile=?1 → 移动端");
        assertFalse((Boolean) ctx.get("isDesktop"));
        assertEquals("is-mobile", ctx.get("viewportClass"));
    }

    @Test void secChUaMobileZeroMarksDesktop() {
        Map<String, Object> ctx = detect("?0", null);
        assertFalse((Boolean) ctx.get("isMobile"));
        assertTrue((Boolean) ctx.get("isDesktop"));
        assertEquals("is-desktop", ctx.get("viewportClass"));
    }

    @Test void iphoneUaFallbackMarksMobile() {
        Map<String, Object> ctx = detect(null, "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15");
        assertTrue((Boolean) ctx.get("isMobile"), "iPhone UA 兜底 → 移动端");
        assertEquals("is-mobile", ctx.get("viewportClass"));
    }

    @Test void androidMobileUaFallbackMarksMobile() {
        Map<String, Object> ctx = detect(null, "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 Mobile");
        assertTrue((Boolean) ctx.get("isMobile"), "Android Mobile UA → 移动端");
        assertFalse((Boolean) ctx.get("isTablet"));
    }

    @Test void ipadUaFallbackMarksTablet() {
        Map<String, Object> ctx = detect(null, "Mozilla/5.0 (iPad; CPU OS 16_0 like Mac OS X) AppleWebKit/605.1.15");
        assertTrue((Boolean) ctx.get("isTablet"), "iPad UA → 平板");
        assertFalse((Boolean) ctx.get("isMobile"));
        assertEquals("is-tablet", ctx.get("viewportClass"));
    }

    @Test void androidTabletUaFallbackMarksTabletNotMobile() {
        // Android 平板（无 "Mobile" 标记）→ 平板而非移动端
        Map<String, Object> ctx = detect(null, "Mozilla/5.0 (Linux; Android 13; SM-X700) AppleWebKit/537.36");
        assertTrue((Boolean) ctx.get("isTablet"), "Android 非 Mobile → 平板");
        assertFalse((Boolean) ctx.get("isMobile"));
    }

    @Test void desktopUaFallbackMarksDesktop() {
        Map<String, Object> ctx = detect(null, "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36");
        assertTrue((Boolean) ctx.get("isDesktop"), "Windows UA → 桌面");
        assertFalse((Boolean) ctx.get("isMobile"));
        assertFalse((Boolean) ctx.get("isTablet"));
        assertEquals("is-desktop", ctx.get("viewportClass"));
    }

    @Test void noHeadersDefaultsToDesktop() {
        Map<String, Object> ctx = service.detect(HttpRequest.GET("/en/home"));
        assertTrue((Boolean) ctx.get("isDesktop"), "无标头 → 桌面默认（测试/预览）");
        assertEquals("is-desktop", ctx.get("viewportClass"));
    }

    @Test void desktopContextStaticReturnsDesktopMap() {
        Map<String, Object> ctx = DeviceService.desktopContext();
        assertTrue((Boolean) ctx.get("isDesktop"));
        assertFalse((Boolean) ctx.get("isMobile"));
        assertEquals("is-desktop", ctx.get("viewportClass"));
    }
}