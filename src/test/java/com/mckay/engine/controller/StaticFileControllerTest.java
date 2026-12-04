package com.mckay.engine.controller;

import com.mckay.engine.service.StaticFileService;
import io.micronaut.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class StaticFileControllerTest {

    @TempDir
    Path tempDir;

    @Test
    void servesStaticFileBytesWithContentType() throws Exception {
        Files.write(tempDir.resolve("site.css"), "body{}".getBytes());
        StaticFileController ctrl = new StaticFileController(new StaticFileService(tempDir.toString()));
        HttpResponse<byte[]> resp = ctrl.route("site.css");
        assertEquals(200, resp.getStatus().getCode());
        assertEquals("body{}", new String(resp.body()));
        assertTrue(resp.getContentType().isPresent());
    }

    @Test
    void missingFileReturns404() {
        StaticFileController ctrl = new StaticFileController(new StaticFileService(tempDir.toString()));
        HttpResponse<byte[]> resp = ctrl.route("nope.css");
        assertEquals(404, resp.getStatus().getCode());
    }
}
