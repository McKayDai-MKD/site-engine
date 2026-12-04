package com.mckay.engine.cache;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class CacheServiceTest {

    private CacheService newService() {
        return new CacheService(new InMemoryCache(), new ObjectMapper(), 300);
    }

    @Test
    void stringValueLoadedOnceOnMiss() {
        CacheService svc = newService();
        AtomicInteger calls = new AtomicInteger();
        String v1 = svc.tryGetStringValue("k", () -> { calls.incrementAndGet(); return "v"; });
        String v2 = svc.tryGetStringValue("k", () -> { calls.incrementAndGet(); return "v"; });
        assertEquals("v", v1);
        assertEquals("v", v2);
        assertEquals(1, calls.get(), "命中缓存后不应再次执行 loader");
    }

    @Test
    void nullValueIsNotCached() {
        CacheService svc = newService();
        AtomicInteger calls = new AtomicInteger();
        assertNull(svc.tryGetStringValue("k", () -> { calls.incrementAndGet(); return null; }));
        assertNull(svc.tryGetStringValue("k", () -> { calls.incrementAndGet(); return null; }));
        assertEquals(2, calls.get(), "null 不写缓存 → 每次重试");
    }

    @Test
    void typedValueRoundTripsThroughJson() {
        CacheService svc = newService();
        List<String> data = List.of("a", "b");
        List<String> cached = svc.tryGetValue("list", () -> data, new TypeReference<List<String>>() {});
        assertEquals(data, cached);
        // 再取一次应命中缓存（loader 不执行）
        List<String> again = svc.tryGetValue("list", () -> List.of("x"), new TypeReference<List<String>>() {});
        assertEquals(data, again);
    }

    @Test
    void putWritesValue() {
        CacheService svc = newService();
        svc.put("k", "v");
        assertEquals("v", svc.get("k"));
    }

    @Test
    void deleteRemovesKey() {
        CacheService svc = newService();
        svc.tryGetStringValue("k", () -> "v");
        svc.delete("k");
        assertNull(svc.get("k"));
    }

    @Test
    void corruptedEntryReloadedOnDeserializationFailure() {
        InMemoryCache cache = new InMemoryCache();
        cache.setex("bad", 300, "not-json"); // 预置无法反序列化的坏数据
        CacheService svc = new CacheService(cache, new ObjectMapper(), 300);
        List<String> result = svc.tryGetValue("bad", () -> List.of("ok"), new TypeReference<List<String>>() {});
        assertEquals(List.of("ok"), result, "反序列化失败应重新加载");
        // 坏数据已被新 JSON 替换
        assertEquals("[\"ok\"]", cache.get("bad"));
    }

    @Test
    void serializationFailureThrowsRuntimeException() {
        CacheService svc = newService();
        Map<String, Object> m = new HashMap<>();
        m.put("self", m); // 自引用 → Jackson 无限递归 → JsonProcessingException
        assertThrows(RuntimeException.class,
                () -> svc.tryGetValue("cyc", () -> m, new TypeReference<Map<String, Object>>() {}));
    }

    @Test
    void concurrentMissExecutesLoaderOncePerKey() throws Exception {
        // stampede 防护：并发未命中同一 key，loader 只执行一次（per-key 锁 + 锁内 double-check）。
        CacheService svc = newService();
        AtomicInteger calls = new AtomicInteger();
        int threads = 16;
        java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(threads);
        java.util.concurrent.atomic.AtomicReference<Throwable> failure = new java.util.concurrent.atomic.AtomicReference<>();
        for (int i = 0; i < threads; i++) {
            new Thread(() -> {
                try {
                    start.await();
                    String v = svc.tryGetStringValue("stampede", () -> {
                        calls.incrementAndGet();
                        try { Thread.sleep(50); } catch (InterruptedException ignored) {}
                        return "loaded";
                    });
                    if (!"loaded".equals(v)) failure.set(new AssertionError("unexpected value"));
                } catch (Throwable e) {
                    failure.set(e);
                } finally {
                    done.countDown();
                }
            }).start();
        }
        start.countDown();
        done.await();
        if (failure.get() != null) throw new RuntimeException(failure.get());
        assertEquals(1, calls.get(),
            "并发未命中同一 key，loader 应只执行一次（stampede 防护），实际执行 " + calls.get() + " 次");
    }

    @Test
    void deleteByPrefixRemovesOnlyMatchingKeys() {
        CacheService svc = newService();
        svc.put("html:en:home", "a");
        svc.put("html:en:about", "b");
        svc.put("strapi:/api/pages", "c");
        svc.deleteByPrefix("html:");
        assertNull(svc.get("html:en:home"));
        assertNull(svc.get("html:en:about"));
        assertEquals("c", svc.get("strapi:/api/pages"), "无关前缀不应被删除");
    }

    @Test
    void deleteByPrefixNoMatchIsNoOp() {
        CacheService svc = newService();
        svc.put("html:en:home", "a");
        svc.deleteByPrefix("nonexistent:");
        assertEquals("a", svc.get("html:en:home"));
    }

    @Test
    void differentKeysLoadIndependently() throws Exception {
        // per-key 锁不应串行化不同 key 的加载。
        CacheService svc = newService();
        AtomicInteger a = new AtomicInteger();
        AtomicInteger b = new AtomicInteger();
        java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(2);
        new Thread(() -> { try { start.await(); svc.tryGetStringValue("ka", () -> { a.incrementAndGet(); return "a"; }); } catch (Exception ignored) {} finally { done.countDown(); } }).start();
        new Thread(() -> { try { start.await(); svc.tryGetStringValue("kb", () -> { b.incrementAndGet(); return "b"; }); } catch (Exception ignored) {} finally { done.countDown(); } }).start();
        start.countDown();
        done.await();
        assertEquals(1, a.get());
        assertEquals(1, b.get());
    }
}
