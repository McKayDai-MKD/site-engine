package com.mckay.engine.controller;

import com.mckay.engine.service.ImgService;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.PathVariable;
import jakarta.inject.Inject;

/** 图片派生端点（§18.2 D20）：GET /img/{ref}?w=&q=&f= → 缩放/格式转换 + immutable 缓存头。 */
@Controller
public class ImgController {
    private final ImgService imgService;

    @Inject
    public ImgController(ImgService imgService) {
        this.imgService = imgService;
    }

    @Get("/img/{+ref}")
    public HttpResponse<byte[]> route(@PathVariable String ref, HttpRequest<?> request) {
        Integer w = intParam(request, "w");
        Integer q = intParam(request, "q");
        String f = request.getParameters().get("f");
        ImgService.ImgResult result = imgService.derive(ref, w, q, f);
        if (result == null) {
            return HttpResponse.notFound();
        }
        return HttpResponse.ok(result.bytes())
            .contentType(result.contentType())
            .header("Cache-Control", "public, max-age=31536000, immutable");
    }

    private Integer intParam(HttpRequest<?> request, String name) {
        String v = request.getParameters().get(name);
        if (v == null || v.isBlank()) return null;
        try {
            return Integer.parseInt(v);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}