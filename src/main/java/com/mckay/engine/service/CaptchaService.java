package com.mckay.engine.service;

import com.mckay.engine.cache.CacheService;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.UUID;

/**
 * 表单验证码：生成随机码 → 存缓存（一次性，TTL）→ 渲染 PNG（base64）。verify 读取并删除
 * （一次性消费，无论对错都删，防重放/爆破）。注入方式：由 EngineBeans @Bean captchaService() 提供（勿加 @Singleton）。
 */
public class CaptchaService {
    private static final String CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"; // 无 0/O/1/I 易混字符
    private static final SecureRandom RANDOM = new SecureRandom();

    private final CacheService cache;
    private final long ttlSeconds;

    public CaptchaService(CacheService cache, long ttlSeconds) {
        this.cache = cache;
        this.ttlSeconds = ttlSeconds;
    }

    /** 生成的验证码：token（隐藏字段）+ image（data:image/png;base64）。code 不返回给客户端。 */
    public record Captcha(String token, String imageBase64) {}

    /** 生成新验证码：随机 5 位码 → 存缓存（key captcha:{token}，TTL）→ 渲染 PNG。 */
    public Captcha generate() {
        String code = randomCode(5);
        String token = UUID.randomUUID().toString();
        cache.put("captcha:" + token, code, ttlSeconds);
        return new Captcha(token, renderImage(code));
    }

    /** 校验并一次性消费：读缓存 → 删 key（无论对错）→ 比较（大小写不敏感）。未知 token/空输入 → false。 */
    public boolean verify(String token, String input) {
        if (token == null || token.isEmpty() || input == null) return false;
        String expected = cache.get("captcha:" + token);
        cache.delete("captcha:" + token);
        return expected != null && expected.equalsIgnoreCase(input.trim());
    }

    private String randomCode(int len) {
        StringBuilder sb = new StringBuilder(len);
        for (int i = 0; i < len; i++) sb.append(CHARS.charAt(RANDOM.nextInt(CHARS.length())));
        return sb.toString();
    }

    /** Java 2D 渲染验证码 PNG（白底 + 噪点线 + 加粗码），headless 安全。 */
    private String renderImage(String code) {
        int w = 130, h = 44;
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, w, h);
        g.setColor(new Color(210, 210, 210));
        for (int i = 0; i < 6; i++) {
            g.drawLine(RANDOM.nextInt(w), RANDOM.nextInt(h), RANDOM.nextInt(w), RANDOM.nextInt(h));
        }
        g.setColor(new Color(40, 40, 40));
        g.setFont(new Font("SansSerif", Font.BOLD, 30));
        g.drawString(code, 12, 32);
        g.dispose();
        try (ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            ImageIO.write(img, "png", baos);
            return Base64.getEncoder().encodeToString(baos.toByteArray());
        } catch (IOException e) {
            throw new IllegalStateException("captcha render failed", e);
        }
    }
}
