package com.mckay.engine.service;

import io.micronaut.http.MediaType;

/** 静态文件解析结果。 */
public record StaticFileResult(boolean success, String filePath, MediaType contentType) {
    public static StaticFileResult notFound() {
        return new StaticFileResult(false, null, null);
    }

    public static StaticFileResult ok(String filePath, MediaType contentType) {
        return new StaticFileResult(true, filePath, contentType);
    }
}
