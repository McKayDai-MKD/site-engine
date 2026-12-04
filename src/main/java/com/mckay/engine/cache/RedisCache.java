package com.mckay.engine.cache;

import java.util.Set;

/** Redis 缓存：把窄接口 RedisBackend 适配成 Cache（生产用 LettuceRedisBackend）。 */
public class RedisCache implements Cache {
    private final RedisBackend backend;

    public RedisCache(RedisBackend backend) {
        this.backend = backend;
    }

    @Override
    public String get(String key) { return backend.get(key); }

    @Override
    public void setex(String key, long ttlSeconds, String value) { backend.setex(key, ttlSeconds, value); }

    @Override
    public void delete(String key) { backend.delete(key); }

    @Override
    public Set<String> listKeys(String prefix) { return backend.listKeys(prefix); }
}
