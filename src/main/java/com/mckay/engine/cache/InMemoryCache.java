package com.mckay.engine.cache;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/** 进程内缓存（测试/默认/无 Redis 环境）：ConcurrentHashMap + 过期时间戳。 */
public class InMemoryCache implements Cache {
    private final Map<String, Entry> store = new ConcurrentHashMap<>();

    private record Entry(String value, long expiresAtMillis) {}

    @Override
    public String get(String key) {
        Entry e = store.get(key);
        if (e == null) return null;
        if (System.currentTimeMillis() > e.expiresAtMillis()) {
            store.remove(key);
            return null;
        }
        return e.value();
    }

    @Override
    public void setex(String key, long ttlSeconds, String value) {
        store.put(key, new Entry(value, System.currentTimeMillis() + ttlSeconds * 1000L));
    }

    @Override
    public void delete(String key) {
        store.remove(key);
    }

    /** 按前缀枚举 key（缓存失效用）；store 是并发 Map，返回快照 Set。 */
    @Override
    public Set<String> listKeys(String prefix) {
        return store.keySet().stream()
            .filter(k -> prefix == null || k.startsWith(prefix))
            .collect(Collectors.toSet());
    }
}
