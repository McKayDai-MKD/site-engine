package com.mckay.engine.controller;

import com.mckay.engine.service.StaticFileResult;
import com.mckay.engine.service.StaticFileService;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.PathVariable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;

/** 静态资源端点：GET /static/{+slug} → 文件字节 + Cache-Control。 */
@Controller
public class StaticFileController {
    private final StaticFileService staticFileService;

    public StaticFileController(StaticFileService staticFileService) {
        this.staticFileService = staticFileService;
    }

    @Get("/static/{+slug}")
    public HttpResponse<byte[]> route(@PathVariable String slug) {
        String path = (slug == null || slug.isEmpty()) ? "home" : slug;
        StaticFileResult result = staticFileService.processStaticFile(path);
        if (!result.success()) {
            return HttpResponse.notFound();
        }
        try {
            byte[] content = Files.readAllBytes(Paths.get(result.filePath()));
            return HttpResponse.ok(content)
                .contentType(result.contentType())
                .header("Cache-Control", "public, max-age=3600");
        } catch (IOException e) {
            return HttpResponse.serverError();
        }
    }
}
