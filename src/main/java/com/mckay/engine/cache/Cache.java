package com.mckay.engine.cache;

import java.util.Set;

/** 缓存最简操作面：get / setex(TTL秒) / delete。 */
public interface Cache {
    String get(String key);
    void setex(String key, long ttlSeconds, String value);
    void delete(String key);

    /**
     * 按前缀枚举 key（用于缓存失效 webhook 的 deleteByPrefix）。
     * 默认 no-op（Redis/不支持枚举的后端返回空集，靠 TTL 兜底）；InMemoryCache 覆盖实现。
     */
    default Set<String> listKeys(String prefix) {
        return Set.of();
    }
}
