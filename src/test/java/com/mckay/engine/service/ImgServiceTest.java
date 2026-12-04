package com.mckay.engine.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** ImgService 派生（§18.2 D20）：缩放/格式转换，f=webp 输出真实 webp（RIFF..WEBP）。 */
class ImgServiceTest {

    @TempDir
    Path tempDir;

    private byte[] png(int w, int h) throws Exception {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    private Path writeSource(String name, byte[] bytes) throws Exception {
        Path src = Files.createDirectories(tempDir.resolve("src"));
        Path f = src.resolve(name);
        Files.write(f, bytes);
        return f;
    }

    private ImgService svc() {
        return new ImgService(tempDir.resolve("src").toString(), tempDir.resolve("cache").toString());
    }

    @Test void deriveWebpReturnsWebpContentTypeAndRiffSignature() throws Exception {
        writeSource("logo.png", png(100, 100));
        ImgService.ImgResult r = svc().derive("logo.png", 50, null, "webp");
        assertNotNull(r, "f=webp 应产出结果");
        assertEquals("image/webp", r.contentType(), "Content-Type 应为 image/webp，实际 " + r.contentType());
        byte[] bytes = r.bytes();
        assertTrue(bytes.length > 12, "webp 字节应足够长");
        String signature = new String(bytes, 0, 4, StandardCharsets.US_ASCII);
        assertEquals("RIFF", signature, "webp 应以 RIFF 头开始，实际 " + signature);
        String fourcc = new String(bytes, 8, 4, StandardCharsets.US_ASCII);
        assertEquals("WEBP", fourcc, "RIFF 后应紧跟 WEBP 标识，实际 " + fourcc);
    }

    @Test void deriveWebpWithoutWidthStillConvertsFormat() throws Exception {
        writeSource("logo.png", png(80, 60));
        ImgService.ImgResult r = svc().derive("logo.png", null, null, "webp");
        assertNotNull(r);
        assertEquals("image/webp", r.contentType());
        String signature = new String(r.bytes(), 0, 4, StandardCharsets.US_ASCII);
        assertEquals("RIFF", signature);
    }

    @Test void deriveJpgStillJpg() throws Exception {
        writeSource("logo.png", png(100, 100));
        ImgService.ImgResult r = svc().derive("logo.png", 50, null, "jpg");
        assertNotNull(r);
        assertEquals("image/jpeg", r.contentType(), "f=jpg 应输出 jpeg");
        byte[] bytes = r.bytes();
        assertEquals(0xFF, bytes[0] & 0xFF);
        assertEquals(0xD8, bytes[1] & 0xFF);
    }

    @Test void deriveNoFormatUsesSourceExt() throws Exception {
        writeSource("logo.png", png(100, 100));
        ImgService.ImgResult r = svc().derive("logo.png", 50, null, null);
        assertNotNull(r);
        assertEquals("image/png", r.contentType(), "无 f 参数应沿用源格式 png");
        BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(r.bytes()));
        assertEquals(50, decoded.getWidth());
    }
}