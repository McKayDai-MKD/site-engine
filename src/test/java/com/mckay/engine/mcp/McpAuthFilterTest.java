package com.mckay.engine.mcp;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MutableHttpResponse;
import org.junit.jupiter.api.Test;
import org.reactivestreams.Publisher;
import reactor.core.publisher.Mono;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/** McpAuthFilter：无 token → 401；正确 bearer → 放行；mcp.enabled=false → 全放行。 */
class McpAuthFilterTest {

    private HttpRequest<?> requestWith(String authorization) {
        return HttpRequest.GET("/mcp")
            .header("Authorization", authorization);
    }

    @Test void correctBearerTokenAuthorized() {
        McpAuthFilter filter = new McpAuthFilter(true, "secret-token");
        assertTrue(filter.authorized(requestWith("Bearer secret-token")));
    }

    @Test void missingAuthorizationDenied() {
        McpAuthFilter filter = new McpAuthFilter(true, "secret-token");
        assertFalse(filter.authorized(HttpRequest.GET("/mcp")));
    }

    @Test void wrongTokenDenied() {
        McpAuthFilter filter = new McpAuthFilter(true, "secret-token");
        assertFalse(filter.authorized(requestWith("Bearer wrong")));
    }

    @Test void disabledFilterAllowsAll() {
        McpAuthFilter filter = new McpAuthFilter(false, "");
        assertTrue(filter.authorized(HttpRequest.GET("/mcp")));
    }

    }