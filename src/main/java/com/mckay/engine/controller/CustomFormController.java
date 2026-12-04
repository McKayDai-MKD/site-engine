package com.mckay.engine.controller;

import com.mckay.engine.service.FormSubmissionService;
import com.mckay.engine.service.SiteResolver;
import io.micronaut.context.annotation.Value;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.PathVariable;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.QueryValue;
import io.micronaut.http.multipart.CompletedFileUpload;
import io.micronaut.http.multipart.CompletedPart;
import io.micronaut.http.multipart.FileUpload;
import io.micronaut.http.server.multipart.MultipartBody;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import jakarta.inject.Inject;
import reactor.core.publisher.Flux;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 自定义表单提交端点：POST /{locale}/internal-api/custom-form。
 * 无文件表单 → urlencoded（Map<String,String>）；含文件字段 → multipart（文件流式写盘 + 大小守卫 OOM）。
 * 响应 JSON {success, code, message?, field?}：蜜罐→200 HONEYPOT；校验→400 VALIDATION_ERROR{field,message}；
 * 限流→429 RATE_LIMITED；附件超限→413 UPLOAD_TOO_LARGE；成功→200 SUCCESS；持久化失败→500 PERSIST_ERROR。
 */
@Controller("/{locale}/internal-api/custom-form")
public class CustomFormController {
    private final FormSubmissionService submissionService;
    private final SiteResolver siteResolver;   // 解析策略（Composite/Fixed；null=单站向后兼容）
    private final long maxUploadBytes;         // OOM 守卫：单次请求附件总大小上限
    private final Path uploadDir;              // 文件落盘目录（交付站本地 uploads，D21）

    @Inject
    public CustomFormController(FormSubmissionService submissionService,
                                SiteResolver siteResolver,
                                @Value("${form.max-upload-bytes:15728640}") long maxUploadBytes,
                                @Value("${form.upload-dir:./wwwroot/uploads}") String uploadDir) {
        this.submissionService = submissionService;
        this.siteResolver = siteResolver;
        this.maxUploadBytes = maxUploadBytes;
        this.uploadDir = Path.of(uploadDir);
    }

    /** 测试/便捷构造：无 siteResolver + 默认上传配置。 */
    public CustomFormController(FormSubmissionService submissionService) {
        this(submissionService, null, 15L * 1024 * 1024, "./wwwroot/uploads");
    }

    /** 测试/便捷构造：带 siteResolver。 */
    public CustomFormController(FormSubmissionService submissionService, SiteResolver siteResolver) {
        this(submissionService, siteResolver, 15L * 1024 * 1024, "./wwwroot/uploads");
    }

    /** @Post 路由（urlencoded）：从请求取客户端 IP → 委托 testable 重载。 */
    @Post(consumes = MediaType.APPLICATION_FORM_URLENCODED)
    public HttpResponse<Map<String, Object>> route(@PathVariable String locale,
                                                   @QueryValue(defaultValue = "") String site,
                                                   @Body Map<String, String> payload,
                                                   HttpRequest<?> request) {
        return submit(locale, resolveSite(request, site), clientIp(request), payload);
    }

    /** @Post 路由（multipart）：解析文本字段 + 文件 → 大小守卫 + 流式写盘 → 委托 submit。
     *  @ExecuteOn(BLOCKING)：此方法要 Flux.block() + 流式文件 I/O，须脱离 Netty 事件循环，
     *  否则 Reactor 抛 "block() not supported"（真实 multipart 上传 500 的根因）。 */
    @Post(consumes = MediaType.MULTIPART_FORM_DATA)
    @ExecuteOn(TaskExecutors.BLOCKING)
    public HttpResponse<Map<String, Object>> routeMultipart(@PathVariable String locale,
                                                            @QueryValue(defaultValue = "") String site,
                                                            @Body MultipartBody body,
                                                            HttpRequest<?> request) {
        String resolvedSite = resolveSite(request, site);
        try {
            List<CompletedPart> parts = Flux.from(body).collectList().block();
            Map<String, String> payload = new LinkedHashMap<>();
            Map<String, List<CompletedFileUpload>> files = new LinkedHashMap<>();
            for (CompletedPart part : parts) {
                if (part instanceof CompletedFileUpload file) {
                    files.computeIfAbsent(file.getName(), k -> new ArrayList<>()).add(file);
                } else {
                    payload.put(part.getName(), new String(part.getBytes(), StandardCharsets.UTF_8));
                }
            }
            // 大小守卫（OOM）：附件总大小超限 → 413，绝不读入内存
            long total = files.values().stream().flatMap(List::stream).mapToLong(FileUpload::getSize).sum();
            if (total > maxUploadBytes) {
                return error(HttpStatus.REQUEST_ENTITY_TOO_LARGE, "UPLOAD_TOO_LARGE",
                    "附件总大小超限");
            }
            // 流式写盘：字段值 = 存盘文件名（多文件逗号连接）
            for (Map.Entry<String, List<CompletedFileUpload>> e : files.entrySet()) {
                payload.put(e.getKey(), storeFiles(e.getValue()));
            }
            return submit(locale, resolvedSite, clientIp(request), payload);
        } catch (Exception e) {
            return error(HttpStatus.INTERNAL_SERVER_ERROR, "UPLOAD_ERROR", e.getMessage());
        }
    }

    /** 流式写盘：每个文件复制到 uploadDir/{uuid}-{filename}，返回存盘文件名列表（逗号连接）。 */
    private String storeFiles(List<CompletedFileUpload> files) throws IOException {
        Files.createDirectories(uploadDir);
        List<String> stored = new ArrayList<>();
        for (CompletedFileUpload file : files) {
            String name = UUID.randomUUID() + "-" + safeFileName(file.getFilename());
            Path target = uploadDir.resolve(name);
            try (InputStream in = file.getInputStream()) {
                Files.copy(in, target);
            }
            stored.add(name);
        }
        return String.join(",", stored);
    }

    private static String safeFileName(String name) {
        if (name == null || name.isBlank()) return "file";
        return name.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    private static HttpResponse<Map<String, Object>> error(HttpStatus status, String code, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("success", false);
        body.put("code", code);
        body.put("message", message);
        return HttpResponse.status(status).contentType(MediaType.APPLICATION_JSON).body(body);
    }

    /** 按请求解析 site：query site 优先，无则 Host 解析兜底（与其它 controller 一致）。 */
    private String resolveSite(HttpRequest<?> request, String querySite) {
        if (querySite != null && !querySite.isEmpty()) return querySite;
        return SiteResolver.resolveOr(siteResolver, request, "");
    }

    /** 可测方法：提交表单并映射响应。ip 由调用方提供（route 层从 request 取）。 */
    public HttpResponse<Map<String, Object>> submit(String locale, String site, String ip,
                                                    Map<String, String> payload) {
        return submit(locale, site, ip, payload, null);
    }

    /** 可测方法（带 HttpRequest 重载，route 层测试）。逻辑同 submit(locale,site,ip,payload)。 */
    public HttpResponse<Map<String, Object>> submit(String locale, String site, String ip,
                                                    Map<String, String> payload, HttpRequest<?> request) {
        FormSubmissionService.SubmissionResult r = submissionService.submit(locale, site, ip, payload);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("success", r.success());
        body.put("code", r.code());
        if (r.message() != null) body.put("message", r.message());
        if (r.field() != null) body.put("field", r.field());
        return HttpResponse.status(HttpStatus.valueOf(r.status()))
            .contentType(MediaType.APPLICATION_JSON).body(body);
    }

    /** 客户端 IP：取 remote address；不可得 → 空串（限流 key 退化为站+表单维度）。 */
    private static String clientIp(HttpRequest<?> request) {
        if (request == null) return "";
        try {
            InetSocketAddress addr = request.getRemoteAddress();
            if (addr == null || addr.getAddress() == null) return "";
            return addr.getAddress().getHostAddress();
        } catch (Exception e) {
            return "";
        }
    }
}
