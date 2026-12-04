package com.mckay.engine.service;

import io.micronaut.context.annotation.Value;
import io.micronaut.http.MediaType;
import jakarta.inject.Singleton;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;

/** 静态文件服务（静态优先）：从 static.files.path 根目录解析文件，MIME 映射 + 路径穿越防护。 */
@Singleton
public class StaticFileService {
    private final Path staticRoot;
    private final Map<String, MediaType> extToMediaType;

    public StaticFileService(@Value("${static.files.path:./wwwroot}") String staticFilesPath) {
        this.staticRoot = Paths.get(staticFilesPath).toAbsolutePath().normalize();
        this.extToMediaType = new HashMap<>();
        extToMediaType.put("html", MediaType.TEXT_HTML_TYPE);
        extToMediaType.put("css", MediaType.TEXT_CSS_TYPE);
        extToMediaType.put("js", MediaType.TEXT_JAVASCRIPT_TYPE);
        extToMediaType.put("json", MediaType.APPLICATION_JSON_TYPE);
        extToMediaType.put("png", MediaType.IMAGE_PNG_TYPE);
        extToMediaType.put("jpg", MediaType.IMAGE_JPEG_TYPE);
        extToMediaType.put("jpeg", MediaType.IMAGE_JPEG_TYPE);
        extToMediaType.put("gif", MediaType.IMAGE_GIF_TYPE);
        extToMediaType.put("svg", MediaType.IMAGE_SVG_TYPE);
        extToMediaType.put("ico", MediaType.IMAGE_X_ICON_TYPE);
        extToMediaType.put("txt", MediaType.TEXT_PLAIN_TYPE);
        extToMediaType.put("xml", MediaType.APPLICATION_XML_TYPE);
        extToMediaType.put("pdf", MediaType.APPLICATION_PDF_TYPE);
        extToMediaType.put("woff2", MediaType.of("font/woff2"));
        extToMediaType.put("woff", MediaType.of("font/woff"));
    }

    /** 解析相对路径 → StaticFileResult。路径穿越（.. 或绝对路径）返回 notFound。 */
    public StaticFileResult processStaticFile(String relativePath) {
        try {
            Path filePath = staticRoot.resolve(relativePath).normalize();
            if (!filePath.startsWith(staticRoot)) {
                return StaticFileResult.notFound();
            }
            if (!Files.isRegularFile(filePath)) {
                return StaticFileResult.notFound();
            }
            String ext = extension(filePath.getFileName().toString());
            MediaType type = extToMediaType.getOrDefault(ext, MediaType.APPLICATION_OCTET_STREAM_TYPE);
            return StaticFileResult.ok(filePath.toString(), type);
        } catch (Exception e) {
            return StaticFileResult.notFound();
        }
    }

    private String extension(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot > 0 ? fileName.substring(dot + 1).toLowerCase() : "";
    }
}
