package com.mckay.engine.cache;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class CacheTest {

    @Test
    void getReturnsNullOnMiss() {
        Cache cache = new InMemoryCache();
        assertNull(cache.get("missing"));
    }

    @Test
    void setexThenGetReturnsValue() {
        Cache cache = new InMemoryCache();
        cache.setex("k", 300, "v");
        assertEquals("v", cache.get("k"));
    }

    @Test
    void valueExpiresAfterTtl() throws InterruptedException {
        Cache cache = new InMemoryCache();
        cache.setex("k", 1, "v");
        assertEquals("v", cache.get("k"));
        Thread.sleep(1200); // ttl=1s → 过期后取 null
        assertNull(cache.get("k"));
    }

    @Test
    void deleteRemovesKey() {
        Cache cache = new InMemoryCache();
        cache.setex("k", 300, "v");
        cache.delete("k");
        assertNull(cache.get("k"));
    }

    @Test
    void setexOverwrites() {
        Cache cache = new InMemoryCache();
        cache.setex("k", 300, "v1");
        cache.setex("k", 300, "v2");
        assertEquals("v2", cache.get("k"));
    }

    @Test
    void listKeysReturnsOnlyMatchingPrefix() {
        InMemoryCache cache = new InMemoryCache();
        cache.setex("html:en:home", 300, "a");
        cache.setex("html:en:about", 300, "b");
        cache.setex("neg:html:en:home", 300, "c");
        cache.setex("strapi:/api/pages", 300, "d");
        assertEquals(Set.of("html:en:home", "html:en:about"), cache.listKeys("html:"));
        assertEquals(Set.of("neg:html:en:home"), cache.listKeys("neg:"));
    }

    @Test
    void listKeysNoMatchReturnsEmpty() {
        InMemoryCache cache = new InMemoryCache();
        cache.setex("html:en:home", 300, "a");
        assertTrue(cache.listKeys("nonexistent:").isEmpty());
    }
}
