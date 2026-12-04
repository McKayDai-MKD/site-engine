package com.mckay.engine.datasource;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
public final class QueryEncoding {
    private QueryEncoding() {}
    public static String encode(String raw) {
        return URLEncoder.encode(raw, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
