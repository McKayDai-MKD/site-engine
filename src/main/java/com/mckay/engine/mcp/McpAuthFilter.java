package com.mckay.engine.mcp;

import io.micronaut.context.annotation.Value;
import io.micronaut.http.HttpRequest;
import jakarta.inject.Singleton;

/**
 * MCP 认证校验（纯逻辑，供 McpController 在请求入口调用）：
 * 要求 Authorization: Bearer &lt;mcp.token&gt;。mcp.enabled=false 时全放行。
 * 不用 @ServerFilter（Micronaut 4 @RequestFilter 不接收 FilterChain 参数，易 500/503），
 * 改为在 controller 内显式校验，抓到 401 返回。
 */
@Singleton
public class McpAuthFilter {
    private final boolean enabled;
    private final String token;

    public McpAuthFilter(@Value("${mcp.enabled:false}") boolean enabled,
                         @Value("${mcp.token:}") String token) {
        this.enabled = enabled;
        this.token = token == null ? "" : token;
    }

    /** 核心认证判断（可测）：Authorization 头必须等于 "Bearer <token>"。禁用时全放行。 */
    public boolean authorized(HttpRequest<?> request) {
        if (!enabled) return true;
        String auth = request.getHeaders().get("Authorization");
        return auth != null && auth.equals("Bearer " + token);
    }
}