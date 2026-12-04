package com.mckay.engine.cache;

import java.util.Set;

/** Redis 最简命令面（get/setex/delete/listKeys）：Lettuce 适配的 seam，测试可注入 fake。 */
public interface RedisBackend {
    String get(String key);
    void setex(String key, long ttlSeconds, String value);
    void delete(String key);

    /** 按前缀枚举 key（缓存失效 deleteByPrefix 用）。默认空集（无 SCAN 的后端靠 TTL 兜底）。 */
    default Set<String> listKeys(String prefix) {
        return Set.of();
    }
}
