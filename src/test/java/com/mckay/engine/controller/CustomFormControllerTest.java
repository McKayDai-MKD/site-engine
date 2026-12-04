package com.mckay.engine.controller;

import com.mckay.engine.service.FormSubmissionService;
import com.mckay.engine.service.SiteResolver;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpRequest;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * CustomFormController：POST /{locale}/internal-api/custom-form → 按 FormSubmissionService 结果映射 JSON
 * 状态（200/400/429/500）。用桩 SubmissionService 隔离校验逻辑，专注 controller 状态/响应体映射。
 */
class CustomFormControllerTest {

    /** 桩：返回预定 SubmissionResult，验证 controller 的 HTTP 状态 + JSON 映射。 */
    private FormSubmissionService stub(FormSubmissionService.SubmissionResult r) {
        return new FormSubmissionService(null, null, null, null) {
            @Override public SubmissionResult submit(String locale, String site, String ip, Map<String, String> payload) {
                return r;
            }
        };
    }

    @Test void successMapsTo200WithMessage() {
        FormSubmissionService.SubmissionResult r = new FormSubmissionService.SubmissionResult(true, 200, "SUCCESS", "Thank you!", null);
        HttpResponse<Map<String, Object>> resp = new CustomFormController(stub(r)).submit("en", "myk", "1.2.3.4", Map.of());
        assertEquals(200, resp.getStatus().getCode());
        assertEquals(true, resp.body().get("success"));
        assertEquals("SUCCESS", resp.body().get("code"));
        assertEquals("Thank you!", resp.body().get("message"));
        assertFalse(resp.body().containsKey("field"), "成功响应不应含 field");
    }

    @Test void validationErrorMapsTo400WithFieldAndMessage() {
        FormSubmissionService.SubmissionResult r = new FormSubmissionService.SubmissionResult(false, 400, "VALIDATION_ERROR", "Please enter your name", "name");
        HttpResponse<Map<String, Object>> resp = new CustomFormController(stub(r)).submit("en", "myk", "1.2.3.4", Map.of());
        assertEquals(400, resp.getStatus().getCode());
        assertEquals(false, resp.body().get("success"));
        assertEquals("name", resp.body().get("field"));
        assertEquals("Please enter your name", resp.body().get("message"));
    }

    @Test void rateLimitedMapsTo429() {
        FormSubmissionService.SubmissionResult r = new FormSubmissionService.SubmissionResult(false, 429, "RATE_LIMITED", "Too many requests", null);
        HttpResponse<Map<String, Object>> resp = new CustomFormController(stub(r)).submit("en", "myk", "1.2.3.4", Map.of());
        assertEquals(429, resp.getStatus().getCode());
        assertEquals(false, resp.body().get("success"));
    }

    @Test void persistFailureMapsTo500() {
        FormSubmissionService.SubmissionResult r = new FormSubmissionService.SubmissionResult(false, 500, "PERSIST_ERROR", "Submission failed", null);
        HttpResponse<Map<String, Object>> resp = new CustomFormController(stub(r)).submit("en", "myk", "1.2.3.4", Map.of());
        assertEquals(500, resp.getStatus().getCode());
        assertEquals(false, resp.body().get("success"));
    }

    @Test void honeypotMapsToSilent200Success() {
        FormSubmissionService.SubmissionResult r = new FormSubmissionService.SubmissionResult(true, 200, "HONEYPOT", null, null);
        HttpResponse<Map<String, Object>> resp = new CustomFormController(stub(r)).submit("en", "myk", "1.2.3.4", Map.of());
        assertEquals(200, resp.getStatus().getCode());
        assertEquals(true, resp.body().get("success"));
        assertFalse(resp.body().containsKey("message"), "蜜罐静默成功不应含 message");
    }

    @Test void routeMethodAcceptsHttpRequest() {
        // 覆盖 @Post 路由方法（带 HttpRequest）能编译并委托到 testable 重载。
        FormSubmissionService.SubmissionResult r = new FormSubmissionService.SubmissionResult(true, 200, "SUCCESS", "Ok", null);
        CustomFormController ctrl = new CustomFormController(stub(r));
        HttpResponse<Map<String, Object>> resp = ctrl.submit("en", "myk", "1.2.3.4", Map.of("name", "A"),
            HttpRequest.POST("/en/internal-api/custom-form", Map.of("name", "A")));
        assertEquals(200, resp.getStatus().getCode());
        assertEquals("Ok", resp.body().get("message"));
    }

    @Test void siteFallsBackToHostWhenQueryEmpty() {
        // 捕获传给 submit 的 site：POST 无 ?site= 参数 → Host 解析兜底（hose.mk-service.cn → "hose"）。
        final String[] capturedSite = {null};
        FormSubmissionService service = new FormSubmissionService(null, null, null, null) {
            @Override public SubmissionResult submit(String locale, String site, String ip, Map<String, String> payload) {
                capturedSite[0] = site;
                return new FormSubmissionService.SubmissionResult(true, 200, "SUCCESS", "Ok", null);
            }
        };
        SiteResolver resolver = SiteResolver.composite(SiteResolver.host("mk-service.cn"), SiteResolver.fixed(""));
        CustomFormController ctrl = new CustomFormController(service, resolver);
        HttpRequest<?> request = HttpRequest.POST("/en/internal-api/custom-form", Map.of())
            .header("Host", "hose.mk-service.cn");
        HttpResponse<Map<String, Object>> resp = ctrl.route("en", "", Map.of(), request);
        assertEquals(200, resp.getStatus().getCode());
        assertEquals("hose", capturedSite[0], "无 ?site= 时应用 Host 解析兜底");
    }

    @Test void querySiteWinsOverHost() {
        // 有 ?site= 参数时优先用参数，不依赖 Host 解析。
        final String[] capturedSite = {null};
        FormSubmissionService service = new FormSubmissionService(null, null, null, null) {
            @Override public SubmissionResult submit(String locale, String site, String ip, Map<String, String> payload) {
                capturedSite[0] = site;
                return new FormSubmissionService.SubmissionResult(true, 200, "SUCCESS", "Ok", null);
            }
        };
        SiteResolver resolver = SiteResolver.composite(SiteResolver.host("mk-service.cn"), SiteResolver.fixed(""));
        CustomFormController ctrl = new CustomFormController(service, resolver);
        HttpRequest<?> request = HttpRequest.POST("/en/internal-api/custom-form", Map.of())
            .header("Host", "other.mk-service.cn");
        ctrl.route("en", "explicit-site", Map.of(), request);
        assertEquals("explicit-site", capturedSite[0], "有 ?site= 参数时优先用参数");
    }
}