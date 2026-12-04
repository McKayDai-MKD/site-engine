package com.mckay.engine.controller;

import com.mckay.engine.service.FormSubmissionService;
import io.micronaut.context.annotation.Property;
import io.micronaut.context.annotation.Replaces;
import io.micronaut.runtime.server.EmbeddedServer;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 表单附件 multipart 端到端（P1-3 补的嵌入式 server 集成测试）：走真实 @Post(multipart) 路由
 * /{locale}/internal-api/custom-form，验证 multipart 解析 + 文件流式写盘 + 大小守卫（OOM）。
 * FormSubmissionService 用 @Replaces 桩替换，聚焦 controller 层 multipart 处理（持久化逻辑已在
 * FormSubmissionServiceTest 覆盖）。请求用 java.net.http 直发 raw multipart（Micronaut JDK client
 * 无内置 MultipartBody 编码器，避开 JSON 误编码坑）。
 */
@MicronautTest(transactional = false)
@Property(name = "form.upload-dir", value = "target/multipart-test-uploads")
@Property(name = "form.max-upload-bytes", value = "1000")
class CustomFormMultipartIntegrationTest {

    private static final String BOUNDARY = "----multipartTestBoundary";

    static final AtomicReference<Map<String, String>> LAST_PAYLOAD = new AtomicReference<>();

    @Replaces(FormSubmissionService.class)
    @Singleton
    static class StubSubmissionService extends FormSubmissionService {
        StubSubmissionService() { super(null, null, null, null); }
        @Override public SubmissionResult submit(String locale, String site, String ip, Map<String, String> payload) {
            LAST_PAYLOAD.set(payload);
            return new SubmissionResult(true, 200, "SUCCESS", "Ok", null);
        }
    }

    @Inject
    EmbeddedServer server;

    @Test
    void multipartUploadStreamsFileAndReturnsSuccess() throws Exception {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("name", "Alice");
        Map<String, byte[]> files = new LinkedHashMap<>();
        files.put("attachment", "hello attachment".getBytes(StandardCharsets.UTF_8));

        HttpResponse<String> resp = sendMultipart(fields, files);
        assertEquals(200, resp.statusCode(), "multipart 提交应 200，实际: " + resp.statusCode() + " body=" + resp.body());
        assertTrue(resp.body().contains("SUCCESS"), "响应体应含 SUCCESS: " + resp.body());

        Map<String, String> payload = LAST_PAYLOAD.get();
        assertNotNull(payload, "submit 应收到 payload");
        assertEquals("Alice", payload.get("name"), "文本字段应原样传入");
        String stored = payload.get("attachment");
        assertNotNull(stored, "文件字段应映射为存盘文件名");
        assertFalse(stored.isBlank(), "存盘文件名不应为空");
        assertTrue(Files.exists(Path.of("target/multipart-test-uploads", stored)), "文件应已写盘: " + stored);
    }

    @Test
    void oversizedUploadReturns413() throws Exception {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("name", "Alice");
        Map<String, byte[]> files = new LinkedHashMap<>();
        files.put("attachment", new byte[2000]); // > max-upload-bytes(1000)

        HttpResponse<String> resp = sendMultipart(fields, files);
        assertEquals(413, resp.statusCode(), "附件超限应 413，实际: " + resp.statusCode() + " body=" + resp.body());
    }

    /** 用 java.net.http 直发 raw multipart 到嵌入 server。 */
    private HttpResponse<String> sendMultipart(Map<String, String> fields, Map<String, byte[]> files)
        throws IOException, InterruptedException {
        byte[] bodyBytes = multipartBody(fields, files);
        java.net.http.HttpRequest req = java.net.http.HttpRequest.newBuilder()
            .uri(URI.create(server.getURL() + "/en/internal-api/custom-form?site=test"))
            .header("Content-Type", "multipart/form-data; boundary=" + BOUNDARY)
            .POST(java.net.http.HttpRequest.BodyPublishers.ofByteArray(bodyBytes))
            .build();
        return java.net.http.HttpClient.newHttpClient()
            .send(req, HttpResponse.BodyHandlers.ofString());
    }

    private static byte[] multipartBody(Map<String, String> fields, Map<String, byte[]> files) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            for (Map.Entry<String, String> e : fields.entrySet()) {
                out.write(("--" + BOUNDARY + "\r\n").getBytes(StandardCharsets.UTF_8));
                out.write(("Content-Disposition: form-data; name=\"" + e.getKey() + "\"\r\n\r\n")
                    .getBytes(StandardCharsets.UTF_8));
                out.write(e.getValue().getBytes(StandardCharsets.UTF_8));
                out.write("\r\n".getBytes(StandardCharsets.UTF_8));
            }
            for (Map.Entry<String, byte[]> e : files.entrySet()) {
                out.write(("--" + BOUNDARY + "\r\n").getBytes(StandardCharsets.UTF_8));
                out.write(("Content-Disposition: form-data; name=\"" + e.getKey()
                    + "\"; filename=\"" + e.getKey() + ".txt\"\r\n").getBytes(StandardCharsets.UTF_8));
                out.write("Content-Type: application/octet-stream\r\n\r\n".getBytes(StandardCharsets.UTF_8));
                out.write(e.getValue());
                out.write("\r\n".getBytes(StandardCharsets.UTF_8));
            }
            out.write(("--" + BOUNDARY + "--\r\n").getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new RuntimeException("multipart body build failed", e);
        }
        return out.toByteArray();
    }
}
