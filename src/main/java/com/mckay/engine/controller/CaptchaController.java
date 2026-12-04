package com.mckay.engine.controller;

import com.mckay.engine.service.CaptchaService;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;

import java.util.LinkedHashMap;
import java.util.Map;

/** 验证码端点：GET /internal-api/captcha → {token, image(base64 PNG)}。每次生成新验证码并存入缓存（一次性）。 */
@Controller("/internal-api/captcha")
public class CaptchaController {
    private final CaptchaService captchaService;

    public CaptchaController(CaptchaService captchaService) {
        this.captchaService = captchaService;
    }

    @Get
    public HttpResponse<Map<String, Object>> captcha() {
        CaptchaService.Captcha c = captchaService.generate();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("token", c.token());
        body.put("image", c.imageBase64());
        return HttpResponse.ok(body).contentType(MediaType.APPLICATION_JSON);
    }
}
