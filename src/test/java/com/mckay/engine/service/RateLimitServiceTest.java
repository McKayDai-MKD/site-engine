package com.mckay.engine.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mckay.engine.cache.CacheService;
import com.mckay.engine.cache.InMemoryCache;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * RateLimitService：per-key 窗口计数器（key cf:rl:{site}:{form}:{ip}），超过 max 拒绝。
 * 用 InMemoryCache 做真实窗口计数断言。
 */
class RateLimitServiceTest {

    private CacheService cache() {
        return new CacheService(new InMemoryCache(), new ObjectMapper(), 300);
    }

    @Test void allowsUpToMaxWithinWindow() {
        RateLimitService rl = new RateLimitService(cache(), 3, 600);
        assertTrue(rl.isAllowed("cf:rl:myk:custom-form-submission:1.2.3.4"), "第 1 次应放行");
        assertTrue(rl.isAllowed("cf:rl:myk:custom-form-submission:1.2.3.4"), "第 2 次应放行");
        assertTrue(rl.isAllowed("cf:rl:myk:custom-form-submission:1.2.3.4"), "第 3 次应放行");
        assertFalse(rl.isAllowed("cf:rl:myk:custom-form-submission:1.2.3.4"), "第 4 次应拒绝（超过 max=3）");
    }

    @Test void keysAreIndependentPerAddress() {
        RateLimitService rl = new RateLimitService(cache(), 1, 600);
        assertTrue(rl.isAllowed("cf:rl:myk:f1:1.2.3.4"));
        rl.isAllowed("cf:rl:myk:f1:1.2.3.4"); // 达到该 IP 上限
        assertFalse(rl.isAllowed("cf:rl:myk:f1:1.2.3.4"), "同 IP 超限应拒绝");
        assertTrue(rl.isAllowed("cf:rl:myk:f1:5.6.7.8"), "不同 IP 应独立计数");
        assertTrue(rl.isAllowed("cf:rl:ujet:f1:1.2.3.4"), "不同站点/表单应独立计数");
    }

    @Test void maxZeroDisallowsAll() {
        RateLimitService rl = new RateLimitService(cache(), 0, 600);
        assertFalse(rl.isAllowed("cf:rl:myk:f1:1.2.3.4"), "max=0 → 全部拒绝");
    }
}