package com.mckay.engine.cache;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * 缓存服务：在 Cache 上加 JSON 序列化 + 未命中加载。null 值不写缓存。
 *
 * stampede 防护：未命中时按 key 加锁（per-key monitor），锁内 double-check 缓存再执行 loader，
 * 防并发请求同一 key 时重复打后端。不同 key 用不同 lock，互不阻塞。
 */
public class CacheService {
    private final Cache cache;
    private final ObjectMapper objectMapper;
    private final long defaultTtlSeconds;
    /** per-key 锁监视器：避免并发未命中同一 key 时重复执行 loader（缓存 stampede）。 */
    private final ConcurrentHashMap<String, Object> locks = new ConcurrentHashMap<>();

    public CacheService(Cache cache, ObjectMapper objectMapper, long defaultTtlSeconds) {
        this.cache = cache;
        this.objectMapper = objectMapper;
        this.defaultTtlSeconds = defaultTtlSeconds;
    }

    public String get(String key) {
        return cache.get(key);
    }

    /** 直接写入缓存（默认 TTL）。 */
    public void put(String key, String value) {
        cache.setex(key, defaultTtlSeconds, value);
    }

    /** 直接写入缓存（指定 TTL 秒）。用于 short-TTL 场景（如缺失页 negative cache marker）。 */
    public void put(String key, String value, long ttlSeconds) {
        cache.setex(key, ttlSeconds, value);
    }

    /** 字符串缓存：命中直接返回；未命中执行 loader 并写入（null 不写）。并发未命中同一 key 时 loader 只执行一次。 */
    public String tryGetStringValue(String key, Supplier<String> loadAction) {
        String cached = cache.get(key);
        if (cached != null) return cached;
        synchronized (lockFor(key)) {
            // double-check：等锁期间另一个线程可能已写入
            cached = cache.get(key);
            if (cached != null) return cached;
            String value = loadAction.get();
            if (value != null) cache.setex(key, defaultTtlSeconds, value);
            return value;
        }
    }

    /** 对象缓存：JSON 序列化存取。同 key 并发未命中只 load 一次。 */
    public <T> T tryGetValue(String key, Supplier<T> loadAction, TypeReference<T> type) {
        String cached = cache.get(key);
        if (cached != null) {
            try {
                return objectMapper.readValue(cached, type);
            } catch (JsonProcessingException e) {
                // 反序列化失败 → 当未命中，重新加载；先删掉坏数据，避免 loader 返回 null 时残留循环
                cache.delete(key);
            }
        }
        synchronized (lockFor(key)) {
            cached = cache.get(key);
            if (cached != null) {
                try {
                    return objectMapper.readValue(cached, type);
                } catch (JsonProcessingException e) {
                    cache.delete(key);
                }
            }
            T value = loadAction.get();
            if (value != null) {
                try {
                    cache.setex(key, defaultTtlSeconds, objectMapper.writeValueAsString(value));
                } catch (JsonProcessingException e) {
                    throw new RuntimeException("Cache serialize failed: " + key, e);
                }
            }
            return value;
        }
    }

    public void delete(String key) {
        cache.delete(key);
    }

    /** 按前缀删除所有缓存 key（缓存失效 webhook 用）。后端不支持枚举（RedisCache 默认 no-op）时无操作，靠 TTL 兜底。 */
    public void deleteByPrefix(String prefix) {
        for (String key : cache.listKeys(prefix)) {
            cache.delete(key);
        }
    }

    /** 取/建 per-key 锁监视器（computeIfAbsent 保证同一 key 同一监视器）。 */
    private Object lockFor(String key) {
        return locks.computeIfAbsent(key, k -> new Object());
    }
}
