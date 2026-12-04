package com.mckay.engine.service;

import io.micronaut.context.annotation.Value;
import jakarta.inject.Singleton;
import net.coobird.thumbnailator.Thumbnails;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;

/**
 * 图片派生服务（§18.2 D20 on-the-fly /img/）：
 * 从源目录读取图片，按需缩放（Thumbnailator），写缓存目录，返回派生图字节 + Content-Type。
 * 源图单一来源（img.source-dir），派生图缓存于 img.cache-dir（immutable 缓存头）。
 */
@Singleton
public class ImgService {
    private final Path sourceDir;
    private final Path cacheDir;

    public ImgService(@Value("${img.source-dir:./wwwroot/uploads}") String sourceDir,
                      @Value("${img.cache-dir:./wwwroot/.img-cache}") String cacheDir) {
        this.sourceDir = Paths.get(sourceDir).toAbsolutePath().normalize();
        this.cacheDir = Paths.get(cacheDir).toAbsolutePath().normalize();
    }

    /** 派生结果：字节 + Content-Type。缺图/穿越 → null（调用方转 404）。 */
    public ImgResult derive(String ref, Integer width, Integer quality, String format) {
        // 路径穿越防护：resolve + normalize 后必须在源目录内。
        Path sourceFile;
        try {
            sourceFile = sourceDir.resolve(ref).normalize();
        } catch (Exception e) {
            return null;
        }
        if (!sourceFile.startsWith(sourceDir) || !Files.isRegularFile(sourceFile)) {
            return null;
        }

        String srcExt = extension(sourceFile.getFileName().toString());
        String outFormat = normalizeFormat(format, srcExt);
        Integer outWidth = (width == null || width <= 0) ? null : width;

        // 无缩放 + 无格式转换 → 直出原图。
        if (outWidth == null && outFormat.equals(srcExt)) {
            try {
                return new ImgResult(Files.readAllBytes(sourceFile), mediaType(srcExt));
            } catch (IOException e) {
                return null;
            }
        }

        // 有派生需求 → 查/生成缓存。
        try {
            Path cached = cacheFile(sourceFile, outWidth, quality, outFormat);
            if (Files.isRegularFile(cached)) {
                return new ImgResult(Files.readAllBytes(cached), mediaType(outFormat));
            }
            byte[] derived = resize(sourceFile, outWidth, quality, outFormat);
            Files.createDirectories(cached.getParent());
            Files.write(cached, derived);
            return new ImgResult(derived, mediaType(outFormat));
        } catch (IOException e) {
            return null;
        }
    }

    private byte[] resize(Path sourceFile, Integer width, Integer quality, String format) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Thumbnails.Builder<java.io.File> builder = Thumbnails.of(sourceFile.toFile());
        if (width != null) {
            builder.width(width);
        } else {
            // 格式转换但无缩放 → 保持原始尺寸（Thumbnailator 要求显式 size）。
            builder.scale(1.0);
        }
        if (quality != null && (quality >= 0 && quality <= 1)) {
            builder.outputQuality(quality.doubleValue());
        }
        builder.outputFormat(format).toOutputStream(out);
        return out.toByteArray();
    }

    /** 缓存文件名：ref + 派生参数 → 唯一，避免碰撞。 */
    private Path cacheFile(Path sourceFile, Integer width, Integer quality, String format) {
        String name = sourceFile.getFileName().toString();
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        return cacheDir.resolve(base + "-w" + (width == null ? "orig" : width)
            + "-q" + (quality == null ? "def" : quality) + "." + format);
    }

    /** 目标格式：f 参数优先；支持 ImageIO 可写格式。webp 由 org.sejda.imageio:webp-imageio 提供 writer。 */
    private String normalizeFormat(String format, String srcExt) {
        if (format == null || format.isBlank()) return srcExt;
        String f = format.toLowerCase(Locale.ROOT);
        return switch (f) {
            case "jpg", "jpeg", "png", "gif", "webp" -> f;
            default -> srcExt; // 未知格式 → 回退源格式
        };
    }

    private String extension(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot > 0 ? fileName.substring(dot + 1).toLowerCase(Locale.ROOT) : "";
    }

    private String mediaType(String ext) {
        return switch (ext) {
            case "png" -> "image/png";
            case "jpg", "jpeg" -> "image/jpeg";
            case "gif" -> "image/gif";
            case "webp" -> "image/webp";
            case "svg" -> "image/svg+xml";
            default -> "application/octet-stream";
        };
    }

    /** 派生结果 record：字节 + MIME。 */
    public record ImgResult(byte[] bytes, String contentType) {}
}