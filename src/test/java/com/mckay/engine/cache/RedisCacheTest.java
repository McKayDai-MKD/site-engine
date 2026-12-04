package com.mckay.engine.cache;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.*;

class RedisCacheTest {

    /** 内存 fake backend：验证 RedisCache 只是透明委托。 */
    private static final class FakeBackend implements RedisBackend {
        final Map<String, String> store = new ConcurrentHashMap<>();
        long lastTtl = -1;
        public String get(String key) { return store.get(key); }
        public void setex(String key, long ttlSeconds, String value) { lastTtl = ttlSeconds; store.put(key, value); }
        public void delete(String key) { store.remove(key); }
        @Override
        public Set<String> listKeys(String prefix) {
            return store.keySet().stream()
                .filter(k -> k.startsWith(prefix))
                .collect(java.util.stream.Collectors.toSet());
        }
    }

    @Test
    void delegatesGetSetexDelete() {
        FakeBackend backend = new FakeBackend();
        RedisCache cache = new RedisCache(backend);
        cache.setex("k", 300, "v");
        assertEquals("v", cache.get("k"));
        cache.delete("k");
        assertNull(cache.get("k"));
    }

    @Test
    void forwardsTtlSecondsToBackend() {
        FakeBackend backend = new FakeBackend();
        RedisCache cache = new RedisCache(backend);
        cache.setex("k", 42, "v");
        // setex 委托透传 ttl（由 Redis 服务端执行过期），fake 记录最后一次 ttl 以验证转发
        assertEquals("v", backend.store.get("k"));
        assertEquals(42, backend.lastTtl);
    }

    @Test
    void listKeysDelegatesToBackendByPrefix() {
        FakeBackend backend = new FakeBackend();
        backend.store.put("html:en:home", "x");
        backend.store.put("html:en:contact", "y");
        backend.store.put("strapi:page", "z");
        RedisCache cache = new RedisCache(backend);
        assertEquals(Set.of("html:en:home", "html:en:contact"), cache.listKeys("html:"));
    }
}
