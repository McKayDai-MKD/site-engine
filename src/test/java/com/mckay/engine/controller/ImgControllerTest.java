package com.mckay.engine.controller;

import com.mckay.engine.service.ImgService;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** /img/ on-the-fly 派生（§18.2 D20）：读取源图 → 缩放 → immutable 缓存头。 */
class ImgControllerTest {

    @TempDir
    Path tempDir;

    private byte[] png(int w, int h) throws Exception {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    private ImgController ctrl(Path sourceDir, Path cacheDir) throws Exception {
        return new ImgController(new ImgService(sourceDir.toString(), cacheDir.toString()));
    }

    @Test void servesResizedImageAtRequestedWidth() throws Exception {
        Path source = Files.createDirectories(tempDir.resolve("src"));
        Files.write(source.resolve("logo.png"), png(100, 100));
        ImgController ctrl = ctrl(source, tempDir.resolve("cache"));

        HttpResponse<byte[]> resp = ctrl.route("logo.png", HttpRequest.GET("/img/logo.png?w=50"));
        assertEquals(200, resp.getStatus().getCode());
        assertTrue(resp.getContentType().isPresent());
        assertEquals("image/png", resp.getContentType().get().toString());
        BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(resp.body()));
        assertEquals(50, decoded.getWidth(), "输出图宽度应为请求的 w=50，实际 " + decoded.getWidth());
    }

    @Test void servesOriginalWhenNoWidth() throws Exception {
        Path source = Files.createDirectories(tempDir.resolve("src"));
        byte[] original = png(80, 60);
        Files.write(source.resolve("orig.png"), original);
        ImgController ctrl = ctrl(source, tempDir.resolve("cache"));

        HttpResponse<byte[]> resp = ctrl.route("orig.png", HttpRequest.GET("/img/orig.png"));
        assertEquals(200, resp.getStatus().getCode());
        assertEquals("image/png", resp.getContentType().get().toString());
    }

    @Test void missingSourceReturns404() throws Exception {
        Path source = Files.createDirectories(tempDir.resolve("src"));
        ImgController ctrl = ctrl(source, tempDir.resolve("cache"));
        HttpResponse<byte[]> resp = ctrl.route("nope.png", HttpRequest.GET("/img/nope.png?w=50"));
        assertEquals(404, resp.getStatus().getCode());
    }

    @Test void pathTraversalRejectedWith404() throws Exception {
        Path source = Files.createDirectories(tempDir.resolve("src"));
        ImgController ctrl = ctrl(source, tempDir.resolve("cache"));
        HttpResponse<byte[]> resp = ctrl.route("../secret.png", HttpRequest.GET("/img/../secret.png?w=50"));
        assertEquals(404, resp.getStatus().getCode());
    }

    @Test void immutableCacheHeaderOnResponse() throws Exception {
        Path source = Files.createDirectories(tempDir.resolve("src"));
        Files.write(source.resolve("logo.png"), png(100, 100));
        ImgController ctrl = ctrl(source, tempDir.resolve("cache"));

        HttpResponse<byte[]> resp = ctrl.route("logo.png", HttpRequest.GET("/img/logo.png?w=50"));
        String cc = resp.getHeaders().get("Cache-Control");
        assertNotNull(cc, "应返回 Cache-Control 头");
        assertTrue(cc.contains("public"), "Cache-Control 应含 public，实际: " + cc);
        assertTrue(cc.contains("max-age=31536000"), "应含 max-age=31536000，实际: " + cc);
        assertTrue(cc.contains("immutable"), "应含 immutable，实际: " + cc);
    }

    @Test void webpFormatReturnsWebpContentType() throws Exception {
        // webp writer 落地后 → f=webp 输出真实 webp（image/webp + RIFF..WEBP），不再回退源格式。
        Path source = Files.createDirectories(tempDir.resolve("src"));
        Files.write(source.resolve("logo.png"), png(100, 100));
        ImgController ctrl = ctrl(source, tempDir.resolve("cache"));

        HttpResponse<byte[]> resp = ctrl.route("logo.png", HttpRequest.GET("/img/logo.png?w=50&f=webp"));
        assertEquals(200, resp.getStatus().getCode());
        assertEquals("image/webp", resp.getContentType().get().toString(), "f=webp 应输出 image/webp");
        byte[] bytes = resp.body();
        assertTrue(bytes.length > 12);
        assertEquals("RIFF", new String(bytes, 0, 4, java.nio.charset.StandardCharsets.US_ASCII));
        assertEquals("WEBP", new String(bytes, 8, 4, java.nio.charset.StandardCharsets.US_ASCII));
    }
}