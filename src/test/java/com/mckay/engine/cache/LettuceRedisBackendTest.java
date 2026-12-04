package com.mckay.engine.cache;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * 真实 Redis 集成冒烟测试（LettuceRedisBackend + RedisCache）。
 *
 * 验证 Lettuce 连接真实 Redis 的 setex/get/delete 与**服务端 TTL 过期**（非 fake backend）。
 * 本地 CI/无 Redis 环境自动跳过（assumeTrue(redisReachable())，不视为失败）。
 *
 * 隔离约定：
 *  - 使用 **db 15**（URI 尾缀 /15），避免污染 db 0 上其他应用数据。
 *  - 所有 key 带唯一前缀 smoke:&lt;test&gt;:&lt;random&gt;，@AfterEach 统一清理。
 */
class LettuceRedisBackendTest {

    /** 真实 Redis 地址（db 15 隔离）。 */
    private static final String REDIS_URI = "redis://localhost:6379/15";
    private static final String HOST = "localhost";
    private static final int PORT = 6379;

    private LettuceRedisBackend backend;
    private final List<String> createdKeys = new ArrayList<>();

    @BeforeEach
    void connect() {
        assumeTrue(redisReachable(), "未检测到本地 Redis（localhost:6379），跳过真实集成测试");
        backend = new LettuceRedisBackend(REDIS_URI);
    }

    @AfterEach
    void cleanup() {
        if (backend != null) {
            for (String key : createdKeys) {
                backend.delete(key);
            }
            backend.close(); // 释放 Lettuce 连接与线程资源，避免泄漏
        }
    }

    /** 冒烟探测：Socket 连 localhost:6379 判 Redis 是否可达。 */
    private static boolean redisReachable() {
        try (Socket socket = new Socket(HOST, PORT)) {
            return socket.isConnected();
        } catch (Exception e) {
            return false;
        }
    }

    /** 生成唯一测试 key（带前缀，@AfterEach 清理）。 */
    private String key(String testName) {
        String k = "smoke:" + testName + ":" + UUID.randomUUID();
        createdKeys.add(k);
        return k;
    }

    @Test
    void roundTripSetexGetDelete() {
        String k = key("roundtrip");
        backend.setex(k, 300, "hello-redis");
        assertEquals("hello-redis", backend.get(k), "setex 后 get 应返回写入值");
        backend.delete(k);
        assertNull(backend.get(k), "delete 后 get 应返回 null");
    }

    @Test
    void ttlExpiresAfterShortTimeout() throws InterruptedException {
        String k = key("ttl");
        backend.setex(k, 1, "expiring");
        assertEquals("expiring", backend.get(k), "写入后立即 get 应命中");
        Thread.sleep(1500); // 等 1.5s > 1s TTL，让服务端真正过期
        assertNull(backend.get(k), "TTL 过期后 get 应返回 null（验证真实服务端过期）");
    }

    @Test
    void cacheServiceRoundTripWithRealBackend() {
        String k = key("cachesvc");
        RedisCache cache = new RedisCache(backend);
        CacheService service = new CacheService(cache, new ObjectMapper(), 300);

        String loaded = service.tryGetStringValue(k, () -> "from-loader");
        assertEquals("from-loader", loaded, "未命中时应执行 loader");
        // 二次命中：直接读缓存，不执行 loader
        String cached = service.tryGetStringValue(k, () -> "should-not-run");
        assertEquals("from-loader", cached, "命中时应返回缓存值而非重新 load");
        service.delete(k);
        assertNull(service.get(k), "delete 后应返回 null");
    }

    @Test
    void cacheServiceTtlExpiry() throws InterruptedException {
        String k = key("cachesvc-ttl");
        RedisCache cache = new RedisCache(backend);
        CacheService service = new CacheService(cache, new ObjectMapper(), 1);
        service.put(k, "short-lived");
        assertEquals("short-lived", service.get(k), "写入后应命中");
        Thread.sleep(1500); // 等 1.5s > 1s TTL
        assertNull(service.get(k), "CacheService 经真实 Redis 的 TTL 过期后应返回 null");
    }

    @Test
    void listKeysScansByPrefix() {
        String prefix = "smoke:scan:" + UUID.randomUUID() + ":";
        String a = prefix + "a";
        String b = prefix + "b";
        createdKeys.add(a);
        createdKeys.add(b);
        backend.setex(a, 300, "1");
        backend.setex(b, 300, "2");
        backend.setex("smoke:unrelated:" + UUID.randomUUID(), 300, "3");

        Set<String> keys = backend.listKeys(prefix);
        assertTrue(keys.contains(a), "listKeys 应含前缀 a");
        assertTrue(keys.contains(b), "listKeys 应含前缀 b");
        assertFalse(keys.stream().anyMatch(k -> k.startsWith("smoke:unrelated:")), "不应含无关前缀 key");
    }
}