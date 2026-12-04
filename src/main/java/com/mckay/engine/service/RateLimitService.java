package com.mckay.engine.service;

import com.mckay.engine.cache.CacheService;

/**
 * 表单提交限流：per-key 窗口计数器（key cf:rl:...），窗口内超过 max 拒绝。
 * 按 IP + 站点 + 表单聚合，@Value 可配 max / window-seconds。非原子计数（够防机器人，
 * 无需严格精确）。注入方式：由 EngineBeans @Bean rateLimitService() 提供（勿加 @Singleton）。
 */
public class RateLimitService {
    private final CacheService cache;
    private final int max;
    private final long windowSeconds;

    public RateLimitService(CacheService cache, int max, long windowSeconds) {
        this.cache = cache;
        this.max = max;
        this.windowSeconds = windowSeconds;
    }

    /** 友好地址（IP），避免 key 注入。 */
    public static String safe(String s) {
        if (s == null) return "";
        return s.replaceAll("[^A-Za-z0-9._:-]", "_");
    }

    /** 窗口内计数 +1；超过 max 返回 false（拒绝）。
     * 实现：读当前计数 → 已满则拒；否则写 count+1（写操作带窗口 TTL，窗口过期自动归零）。 */
    public synchronized boolean isAllowed(String key) {
        String v = cache.get(key);
        int count = 0;
        if (v != null) {
            try {
                count = Integer.parseInt(v);
            } catch (NumberFormatException ignored) {
                // 脏数据 → 当 0 重新计数
            }
        }
        if (count >= max) return false;
        cache.put(key, String.valueOf(count + 1), windowSeconds);
        return true;
    }
}