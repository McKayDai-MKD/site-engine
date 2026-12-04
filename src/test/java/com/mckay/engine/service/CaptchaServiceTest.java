package com.mckay.engine.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mckay.engine.cache.CacheService;
import com.mckay.engine.cache.InMemoryCache;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CaptchaServiceTest {

    private static CaptchaService newService(InMemoryCache mem) {
        CacheService cache = new CacheService(mem, new ObjectMapper(), 300);
        return new CaptchaService(cache, 300);
    }

    @Test
    void generateProducesTokenAndImage() {
        InMemoryCache mem = new InMemoryCache();
        CaptchaService svc = newService(mem);
        CaptchaService.Captcha c = svc.generate();
        assertNotNull(c.token());
        assertNotNull(c.imageBase64());
        assertFalse(c.imageBase64().isEmpty());
    }

    @Test
    void verifyConsumesOneTime() {
        InMemoryCache mem = new InMemoryCache();
        CaptchaService svc = newService(mem);
        CaptchaService.Captcha c = svc.generate();
        String code = mem.get("captcha:" + c.token());
        assertNotNull(code, "验证码应存缓存");

        assertTrue(svc.verify(c.token(), code), "正确码应通过");
        assertFalse(svc.verify(c.token(), code), "一次性：二次 verify 应失败");
    }

    @Test
    void verifyRejectsWrongAndMissing() {
        InMemoryCache mem = new InMemoryCache();
        CaptchaService svc = newService(mem);
        CaptchaService.Captcha c = svc.generate();
        assertFalse(svc.verify(c.token(), "WRONG"), "错误码应拒绝");
        assertFalse(svc.verify("no-such-token", "ABC"), "未知 token 应拒绝");
        assertFalse(svc.verify(c.token(), null), "空输入应拒绝");
    }
}
