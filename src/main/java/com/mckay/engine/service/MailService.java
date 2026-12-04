package com.mckay.engine.service;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 邮件通知 路B（§8.3/D9）：best-effort HTTP POST 渲染后的邮件到独立 email 微服务（site-email）。
 *
 * 语义：任何失败（send-url 为空、网络异常、非 2xx）→ 记录日志返回 {@code false}，绝不抛。
 * 保证路B 失败不打断 路A（CRM 持久化）——由调用方（{@link FormSubmissionService}）在持久化成功后调用。
 * 注入方式：由 EngineBeans @Bean mailService() 提供（勿加 @Singleton 防双候选）。
 *
 * 多租户：SMTP 发件人/收件人由 email 微服务按 site（site-config）解析；本服务只传 site + to（to 可空，
 * 空则由 email 微服务回退 site-config.notificationEmail）。不再有引擎级 defaultFrom/defaultRecipient。
 */
public class MailService {
    private static final Logger LOG = LoggerFactory.getLogger(MailService.class);

    private final HttpClient httpClient;
    private final ObjectMapper mapper;
    private final String sendUrl;
    private final String emailApiToken;

    public MailService(ObjectMapper mapper, String sendUrl) {
        this(newHttp11Client(), mapper, sendUrl, "");
    }

    public MailService(ObjectMapper mapper, String sendUrl, String emailApiToken) {
        this(newHttp11Client(), mapper, sendUrl, emailApiToken);
    }

    public MailService(HttpClient httpClient, ObjectMapper mapper, String sendUrl, String emailApiToken) {
        this.httpClient = httpClient;
        this.mapper = mapper;
        this.sendUrl = sendUrl;
        this.emailApiToken = emailApiToken == null ? "" : emailApiToken;
    }

    /** HTTP/1.1 客户端：与 StrapiClient 一致（本地 HTTP/1.1 服务互操作，避免 ALPN/HTTP2 协商挂起）。 */
    private static HttpClient newHttp11Client() {
        return HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    }

    /**
     * 发送一封邮件。best-effort：失败返回 false（不抛）。
     * POST JSON: {site, to, subject, html} 到 email.send-url；to 可空（email 服务按 site-config 解析）。
     */
    public boolean send(String subject, String htmlBody, String recipient, String site) {
        if (sendUrl == null || sendUrl.isBlank()) {
            LOG.warn("email send skipped: send-url blank");
            return false;
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("site", site == null ? "" : site);
        body.put("to", recipient == null ? "" : recipient);
        body.put("subject", subject);
        body.put("html", htmlBody);
        try {
            String json = mapper.writeValueAsString(body);
            HttpRequest.Builder rb = HttpRequest.newBuilder()
                .uri(URI.create(sendUrl))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json");
            if (!emailApiToken.isBlank()) {
                rb.header("X-Email-Token", emailApiToken);
            }
            HttpRequest request = rb.POST(HttpRequest.BodyPublishers.ofString(json)).build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 300) {
                LOG.warn("email send HTTP {} via {} for site={}", response.statusCode(), sendUrl, site);
                return false;
            }
            LOG.info("form-submission email sent to {} via {} (site={})", recipient, sendUrl, site);
            return true;
        } catch (IOException | InterruptedException e) {
            Thread.currentThread().interrupt();
            LOG.warn("email send failed via {} for site={}: {}", sendUrl, site, e.toString());
            return false;
        } catch (Exception e) {
            LOG.warn("email send failed via {} for site={}: {}", sendUrl, site, e.toString());
            return false;
        }
    }
}
