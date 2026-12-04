package com.mckay.engine.datasource;

import com.mckay.engine.cache.CacheService;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/** Strapi REST 数据层：token 认证（x-api-token 或 Authorization: Bearer）+ GET 查询路径 → JSON 字符串。 */
public class StrapiClient {
    private final HttpClient httpClient;
    private final String baseUrl;
    private final String apiToken;
    private final CacheService cacheService; // null = 不缓存
    /** 认证模式：默认 x-api-token（Example headless-cms 规范）；legacy Strapi 用 bearer（Authorization: Bearer）。 */
    private final boolean bearerAuth;

    /** HTTP/1.1 客户端：Strapi 本地 Koa 的 HTTP/2 (ALPN) 协商会挂起，强制 1.1 可互操作。 */
    static HttpClient newHttp11Client() {
        return HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    }

    public StrapiClient(String baseUrl, String apiToken) {
        this(newHttp11Client(), baseUrl, apiToken, null);
    }

    public StrapiClient(HttpClient httpClient, String baseUrl, String apiToken) {
        this(httpClient, baseUrl, apiToken, null);
    }

    /** 3 参 String,String,CacheService 与 String,String,String 不同但用户代码可能二义;保留 x-api-token 默认。 */
    public StrapiClient(String baseUrl, String apiToken, CacheService cacheService) {
        this(newHttp11Client(), baseUrl, apiToken, cacheService, false);
    }

    /** 显式认证模式（baseUrl, apiToken, "x-api-token"|"bearer"）。 */
    public StrapiClient(String baseUrl, String apiToken, String authMode) {
        this(newHttp11Client(), baseUrl, apiToken, null, "bearer".equalsIgnoreCase(authMode));
    }

    /** 显式认证模式 + 缓存（EngineBeans 装配用）。 */
    public StrapiClient(String baseUrl, String apiToken, String authMode, CacheService cacheService) {
        this(newHttp11Client(), baseUrl, apiToken, cacheService, "bearer".equalsIgnoreCase(authMode));
    }

    public StrapiClient(HttpClient httpClient, String baseUrl, String apiToken, CacheService cacheService) {
        this(httpClient, baseUrl, apiToken, cacheService, false);
    }

    private StrapiClient(HttpClient httpClient, String baseUrl, String apiToken, CacheService cacheService,
                         boolean bearerAuth) {
        this.httpClient = httpClient;
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.apiToken = apiToken;
        this.cacheService = cacheService;
        this.bearerAuth = bearerAuth;
    }

    /** GET baseUrl + path，返回 JSON 响应体。带缓存时按完整路径缓存。 */
    public String get(String path) {
        if (cacheService == null) {
            return httpGet(path);
        }
        return cacheService.tryGetStringValue("strapi:" + path, () -> httpGet(path));
    }

    private String httpGet(String path) {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
            .uri(URI.create(baseUrl + path))
            .timeout(Duration.ofSeconds(10))
            .GET();
        if (bearerAuth) {
            builder.header("Authorization", "Bearer " + apiToken);
        } else {
            builder.header("x-api-token", apiToken);
        }
        HttpRequest request = builder.build();
        try {
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 300) {
                throw new StrapiQueryException("Strapi GET " + path + " -> HTTP " + response.statusCode());
            }
            return response.body();
        } catch (IOException | InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new StrapiQueryException("Strapi GET failed: " + path, e);
        }
    }

    /** POST baseUrl + path，JSON body，返回 JSON 响应体。复用认证头模式 + HTTP/1.1，>=300 抛 StrapiQueryException。
     * 写操作不缓存（与 get() 的 GET-语义缓存 key 互不冲突）。 */
    public String post(String path, String jsonBody) {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
            .uri(URI.create(baseUrl + path))
            .timeout(Duration.ofSeconds(10))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(jsonBody));
        if (bearerAuth) {
            builder.header("Authorization", "Bearer " + apiToken);
        } else {
            builder.header("x-api-token", apiToken);
        }
        HttpRequest request = builder.build();
        try {
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 300) {
                throw new StrapiQueryException("Strapi POST " + path + " -> HTTP " + response.statusCode());
            }
            return response.body();
        } catch (IOException | InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new StrapiQueryException("Strapi POST failed: " + path, e);
        }
    }
}
