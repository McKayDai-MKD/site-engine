package com.mckay.engine.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mckay.engine.datasource.StrapiClient;
import com.mckay.engine.datasource.StrapiQueryException;
import com.mckay.engine.model.CustomForm;
import com.mckay.engine.model.FormField;
import com.mckay.engine.render.LiquidProcessor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 自定义表单提交（询盘线索）：校验链（蜜罐 → 限流 → 必填 → 格式）→ 持久化到 custom-form-submission
 * （FEEDBACK 段，POST ?status=published 使 CRM 读到已发布线索）。payload 按键 dataFormFieldId。
 * 注入方式：由 EngineBeans @Bean formSubmissionService() 提供（勿加 @Singleton）。
 */
public class FormSubmissionService {
    private static final Logger LOG = LoggerFactory.getLogger(FormSubmissionService.class);
    private static final String SUBMISSION_PATH = "/api/custom-form-submissions?status=published";
    private static final String EMAIL_RE = "^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$";
    private static final String PHONE_RE = "^[+0-9()\\s\\-.]{6,20}$";

    private final FormService formService;
    private final RateLimitService rateLimit;
    private final StrapiClient client;
    private final ObjectMapper mapper;
    private final MailService mailService;   // null = 不启用路B 邮件通知（测试/历史 4 参构造）
    private final LiquidProcessor liquidProcessor;
    private final CaptchaService captchaService; // null = 不启用验证码（测试/历史构造向后兼容）

    /** 历史 4 参构造：不启用路B 邮件通知 + 验证码（mailService/captchaService 为 null）。保留现有测试/调用语义。 */
    public FormSubmissionService(FormService formService, RateLimitService rateLimit, StrapiClient client,
                                 ObjectMapper mapper) {
        this(formService, rateLimit, client, mapper, null, new LiquidProcessor(), null);
    }

    /** 完整构造（无验证码）：mailService 非空时，mailTemplate 非空 → 渲染 + best-effort 发送路B 邮件。 */
    public FormSubmissionService(FormService formService, RateLimitService rateLimit, StrapiClient client,
                                 ObjectMapper mapper, MailService mailService, LiquidProcessor liquidProcessor) {
        this(formService, rateLimit, client, mapper, mailService, liquidProcessor, null);
    }

    /** 完整构造 + 验证码：captchaService 非空时，提交先校验一次性验证码（§8.3 校验链第一步）。 */
    public FormSubmissionService(FormService formService, RateLimitService rateLimit, StrapiClient client,
                                 ObjectMapper mapper, MailService mailService, LiquidProcessor liquidProcessor,
                                 CaptchaService captchaService) {
        this.formService = formService;
        this.rateLimit = rateLimit;
        this.client = client;
        this.mapper = mapper;
        this.mailService = mailService;
        this.liquidProcessor = liquidProcessor;
        this.captchaService = captchaService;
    }

    /** 校验+提交结果：HTTP status + 业务 code + message + 出错字段（可选）。controller 据此映射响应。 */
    public record SubmissionResult(boolean success, int status, String code, String message, String field) {
    }

    /** 处理一次表单提交。返回结果（永不抛，controller 映射 HTTP 状态）。 */
    public SubmissionResult submit(String locale, String site, String ip, Map<String, String> payload) {
        // 0) 验证码（§8.3 校验链第一步）：captchaService 启用时，先校验一次性验证码。
        if (captchaService != null) {
            String token = payload.get("captchaToken");
            String input = payload.get("captcha");
            if (!captchaService.verify(token, input)) {
                return new SubmissionResult(false, 400, "CAPTCHA_ERROR", "验证码错误或已过期", "captcha");
            }
        }

        // 1) 蜜罐：机器人填了隐藏字段 → 静默成功（不持久化，不暴露）。
        String website = payload.get("website");
        if (website != null && !website.isBlank()) {
            return new SubmissionResult(true, 200, "HONEYPOT", null, null);
        }

        // 2) 表单定位：formDocumentId 隐藏字段 → 表单定义（校验格式/必填）。
        String documentId = payload.get("formDocumentId");
        if (documentId == null || documentId.isBlank()) {
            return new SubmissionResult(false, 400, "FORM_NOT_FOUND", "Form not found", null);
        }
        CustomForm form = formService.getForm(documentId, site);
        if (form == null) {
            return new SubmissionResult(false, 400, "FORM_NOT_FOUND", "Form not found", null);
        }

        // 3) 限流：按 站点+dataFormId+IP 窗口计数。
        String rlKey = "cf:rl:" + RateLimitService.safe(site) + ":" + RateLimitService.safe(form.dataFormId())
            + ":" + RateLimitService.safe(ip);
        if (!rateLimit.isAllowed(rlKey)) {
            return new SubmissionResult(false, 429, "RATE_LIMITED",
                "Too many requests, please try again later", null);
        }

        // 4) 校验：必填 + 格式（用表单定义的 i18n 错误文案）。
        for (FormField field : form.fields()) {
            String fid = formFieldId(field);
            String value = payload.get(fid);
            boolean empty = value == null || value.isBlank();
            if (field.required() && empty) {
                return new SubmissionResult(false, 400, "VALIDATION_ERROR", emptyMessage(field), fid);
            }
            if (!empty && !formatOk(field, value)) {
                return new SubmissionResult(false, 400, "VALIDATION_ERROR", formatMessage(field), fid);
            }
        }

        // 5) 持久化：表单字段按键 dataFormFieldId 进 payload（JSON 字段，schema 校验），元数据在顶层。
        Map<String, Object> payloadMap = new LinkedHashMap<>();
        for (FormField field : form.fields()) {
            String fid = formFieldId(field);
            String value = payload.get(fid);
            if (value != null && !value.isBlank()) payloadMap.put(fid, value);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("payload", payloadMap);
        data.put("formDocumentId", documentId);
        data.put("formSlug", form.slug());
        data.put("dataFormId", form.dataFormId());
        data.put("ip", ip);
        data.put("locale", locale);
        data.put("site", site);
        try {
            client.post(SUBMISSION_PATH, mapper.writeValueAsString(Map.of("data", data)));
        } catch (StrapiQueryException | com.fasterxml.jackson.core.JsonProcessingException e) {
            LOG.error("custom-form submission persist failed (form={}, ip={}): {}", documentId, ip, e.toString());
            return new SubmissionResult(false, 500, "PERSIST_ERROR",
                "Submission failed, please try again", null);
        }
        // 6) 邮件通知 路B（§8.3/D9）：mailTemplate 非空 → 渲染（payload + 元数据）→ MailService 发送。
        //    严格 best-effort：路B 失败绝不打断路A（CRM 已持久化成功）——send 内部吞异常，此处仅空指针/模板异常兜底。
        if (mailService != null && form.mailTemplate() != null && !form.mailTemplate().isBlank()) {
            sendEmail(form, locale, site, ip, payloadMap);
        }
        String successMsg = form.submittedSuccessMessage() == null ? "Thank you!" : form.submittedSuccessMessage();
        return new SubmissionResult(true, 200, "SUCCESS", successMsg, null);
    }

    /** 渲染表单 mailTemplate（Liquid，变量 = 提交字段 + 元数据的平铺 map）并 best-effort 发送。异常兜底不抛。 */
    private void sendEmail(CustomForm form, String locale, String site, String ip,
                           Map<String, Object> payloadMap) {
        try {
            Map<String, Object> variables = new HashMap<>(payloadMap);
            variables.put("locale", locale);
            variables.put("site", site);
            variables.put("ip", ip);
            variables.put("formSlug", form.slug());
            String subject = "New form submission from " + (site == null ? "" : site);
            String html = liquidProcessor.render(form.mailTemplate(), variables);
            mailService.send(subject, html, form.mailTo(), site);
        } catch (Exception e) {
            LOG.warn("custom-form email (路B) skipped for form={}: {}", form.slug(), e.toString());
        }
    }

    /** dataFormFieldId 缺省回退 name。 */
    private static String formFieldId(FormField field) {
        return (field.dataFormFieldId() == null || field.dataFormFieldId().isEmpty())
            ? field.name() : field.dataFormFieldId();
    }

    private static String emptyMessage(FormField field) {
        return (field.ifEmptyErrorMessage() == null || field.ifEmptyErrorMessage().isBlank())
            ? "This field is required" : field.ifEmptyErrorMessage();
    }

    private static String formatMessage(FormField field) {
        return (field.ifFormatErrorMessage() == null || field.ifFormatErrorMessage().isBlank())
            ? "Invalid format" : field.ifFormatErrorMessage();
    }

    /** 格式校验：field.format() 自定义正则优先；否则按 type 默认（Email/Phone/Number）。 */
    private static boolean formatOk(FormField field, String value) {
        String custom = field.format();
        if (custom != null && !custom.isBlank()) return value.matches(custom);
        String type = field.type() == null ? "Text" : field.type();
        switch (type) {
            case "Email": return value.matches(EMAIL_RE);
            case "Phone": return value.matches(PHONE_RE);
            case "Number": return isNumber(value);
            default: return true; // Text/TextArea/Radio/Select/Date/Checkbox 无默认格式约束
        }
    }

    private static boolean isNumber(String s) {
        try {
            Double.parseDouble(s.trim());
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }
}