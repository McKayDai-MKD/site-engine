package com.mckay.engine.service;

import io.micronaut.http.MediaType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class StaticFileServiceTest {

    @TempDir
    Path tempDir;

    @Test
    void resolvesExistingFileWithContentType() throws Exception {
        Files.createDirectories(tempDir.resolve("en"));
        Files.write(tempDir.resolve("en/home.html"), "<h1>hi</h1>".getBytes());
        Files.write(tempDir.resolve("site.css"), "body{}".getBytes());
        StaticFileService svc = new StaticFileService(tempDir.toString());

        StaticFileResult html = svc.processStaticFile("en/home.html");
        assertTrue(html.success());
        assertEquals(MediaType.TEXT_HTML_TYPE, html.contentType());

        StaticFileResult css = svc.processStaticFile("site.css");
        assertTrue(css.success());
        assertEquals(MediaType.TEXT_CSS_TYPE, css.contentType());
    }

    @Test
    void missingFileReturnsFailure() {
        StaticFileService svc = new StaticFileService(tempDir.toString());
        assertFalse(svc.processStaticFile("nope.html").success());
    }

    @Test
    void blocksPathTraversal() throws Exception {
        StaticFileService svc = new StaticFileService(tempDir.toString());
        assertFalse(svc.processStaticFile("../../etc/passwd").success());
        assertFalse(svc.processStaticFile("/absolute/path").success());
    }

    @Test
    void unknownExtensionFallsBackToOctetStream() throws Exception {
        Files.write(tempDir.resolve("data.bin"), new byte[]{1, 2});
        StaticFileService svc = new StaticFileService(tempDir.toString());
        assertEquals(MediaType.APPLICATION_OCTET_STREAM_TYPE, svc.processStaticFile("data.bin").contentType());
    }
}
