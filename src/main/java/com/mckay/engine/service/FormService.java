package com.mckay.engine.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mckay.engine.cache.CacheService;
import com.mckay.engine.datasource.StrapiClient;
import com.mckay.engine.model.CustomForm;
import com.mckay.engine.model.FormField;
import com.mckay.engine.section.Section;
import com.mckay.engine.section.SectionRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Iterator;
import java.util.List;

/**
 * 自定义表单读取 + 渲染（custom-form 集合，BUSINESS 段）：按 documentId 低层 StrapiClient 直读，
 * 缓存（key custom-form:{docId}）+ 分区 gate + 失败降级 null；renderHtml 把表单定义渲染为完整表单 HTML。
 * 注入方式：由 EngineBeans @Bean formService() 提供（勿加 @Singleton，否则与 @Bean 冲突双候选）。
 */
public class FormService {
    private static final Logger LOG = LoggerFactory.getLogger(FormService.class);
    private static final String BASE = "/api/custom-forms/";

    private final StrapiClient client;
    private final SectionRegistry sections;
    private final CacheService cache;
    private final ObjectMapper mapper;
    private final CaptchaService captchaService; // null = 不渲染验证码块（测试/历史构造向后兼容）

    public FormService(StrapiClient client, SectionRegistry sections, CacheService cache, ObjectMapper mapper) {
        this(client, sections, cache, mapper, null);
    }

    public FormService(StrapiClient client, SectionRegistry sections, CacheService cache, ObjectMapper mapper,
                       CaptchaService captchaService) {
        this.client = client;
        this.sections = sections;
        this.cache = cache;
        this.mapper = mapper;
        this.captchaService = captchaService;
    }

    /** 按 documentId 取自定义表单；未知/失败 → null。带缓存（key custom-form:{docId}，单站向后兼容）。 */
    public CustomForm getForm(String documentId) {
        return getForm(documentId, "");
    }

    /** 按 documentId + site 取表单；缓存 key 含 site（多租户隔离，防跨站串缓存）。 */
    public CustomForm getForm(String documentId, String site) {
        if (documentId == null || documentId.isEmpty()) return null;
        String keySite = (site == null || site.isEmpty()) ? "shared" : site;
        return cache.tryGetValue("custom-form:" + keySite + ":" + documentId,
            () -> load(documentId), new TypeReference<CustomForm>() {});
    }

    /** 从 Strapi 拉单条 custom-form；分区 gate 违规抛 IllegalArgumentException（配置错误 fail-closed），
     * 其余（HTTP 失败/解析失败/未找到）降级 null（render 永不抛）。 */
    private CustomForm load(String documentId) {
        if (!sections.is("custom-form", Section.BUSINESS)) {
            throw new IllegalArgumentException("custom-form must be BUSINESS section, got: "
                + sections.sectionOf("custom-form"));
        }
        try {
            // 深层 populate：repeatable 组件字段（fields）默认不返回，必须 populate[fields][populate]=*
            // 才返回嵌套子组件（真实 Strapi 实测，与 getPage 的 dataSources 同坑）。
            JsonNode root = mapper.readTree(client.get(BASE + documentId + "?populate[fields][populate]=*"));
            JsonNode data = root.path("data");
            if (data == null || data.isNull() || data.isEmpty()) {
                LOG.warn("custom-form {} not found, returning null", documentId);
                return null;
            }
            return mapper.treeToValue(data, CustomForm.class);
        } catch (Exception e) {
            LOG.warn("custom-form {} read failed, returning null: {}", documentId, e.toString());
            return null;
        }
    }

    /** 渲染完整表单 HTML（提交端点 /{locale}/internal-api/custom-form，含隐藏 formDocumentId + 蜜罐 website）。
     *  含文件字段时加 enctype=multipart/form-data（否则保持 urlencoded，向后兼容）。 */
    public String renderHtml(CustomForm form, String locale) {
        StringBuilder sb = new StringBuilder();
        sb.append("<form action=\"/").append(locale).append("/internal-api/custom-form\"")
            .append(" method=\"post\" class=\"cc-custom-form\" novalidate");
        if (hasFileField(form)) sb.append(" enctype=\"multipart/form-data\"");
        sb.append(">");
        sb.append("<input type=\"hidden\" name=\"formDocumentId\" value=\"")
            .append(form.documentId()).append("\"/>");
        // 蜜罐：真实用户不可见，机器人填了即拒（FormSubmissionService 识别后静默成功）。
        sb.append("<div class=\"cc-form-honeypot\" hidden aria-hidden=\"true\">")
            .append("<input type=\"text\" name=\"website\" tabindex=\"-1\" autocomplete=\"off\"/>")
            .append("</div>");
        // 验证码（§8.3 校验链第一步）：内联脚本从 /internal-api/captcha 拉新验证码（token + 图），
        // 避免页面 HTML 被缓存时共享一次性 token。captchaService 为 null（测试/未启用）时不渲染。
        if (captchaService != null) {
            sb.append("<div class=\"cc-form-captcha\">")
                .append("<img class=\"cc-captcha-img\" alt=\"captcha\" style=\"display:none\"/>")
                .append("<input type=\"hidden\" name=\"captchaToken\" class=\"cc-captcha-token\"/>")
                .append("<input type=\"text\" name=\"captcha\" placeholder=\"验证码\" autocomplete=\"off\" class=\"cc-captcha-input\"/>")
                .append("</div>")
                .append("<script>fetch('/internal-api/captcha').then(function(r){return r.json()}).then(function(d){")
                .append("var t=document.querySelector('.cc-captcha-token');if(t)t.value=d.token;")
                .append("var i=document.querySelector('.cc-captcha-img');if(i){i.src='data:image/png;base64,'+d.image;i.style.display='block';}")
                .append("});</script>");
        }
        for (FormField field : form.fields()) {
            appendField(sb, field);
        }
        sb.append("<button type=\"submit\" class=\"cc-form-submit\">")
            .append(form.submitButtonText() == null ? "Submit" : escape(form.submitButtonText()))
            .append("</button>");
        sb.append("<div class=\"cc-form-success\" hidden>")
            .append(form.submittedSuccessMessage() == null ? "" : escape(form.submittedSuccessMessage()))
            .append("</div>");
        sb.append("</form>");
        return sb.toString();
    }

    /** 渲染单个字段。文件字段（UploadFile/FileMultiple）渲染为 file input。字段 name 用 dataFormFieldId。 */
    private void appendField(StringBuilder sb, FormField field) {
        String fid = field.dataFormFieldId();
        if (fid == null || fid.isEmpty()) fid = field.name();
        String type = field.type() == null ? "Text" : field.type();
        if ("FileMultiple".equals(type) || "UploadFile".equals(type)) {
            String multiple = "FileMultiple".equals(type) ? " multiple" : "";
            sb.append("<div class=\"cc-form-field\" data-field=\"").append(escape(fid)).append("\">");
            if (field.label() != null && !field.label().isEmpty()) {
                sb.append("<label class=\"cc-form-label\">").append(escape(field.label())).append("</label>");
            }
            sb.append("<input type=\"file\" name=\"").append(escape(fid)).append("\"").append(multiple).append("/>");
            sb.append("</div>");
            return;
        }
        sb.append("<div class=\"cc-form-field\" data-field=\"").append(escape(fid)).append("\">");
        if (field.label() != null && !field.label().isEmpty()) {
            sb.append("<label class=\"cc-form-label\" for=\"").append(escape(fid)).append("\">")
                .append(escape(field.label())).append("</label>");
        }
        appendControl(sb, field, type, fid);
        sb.append("</div>");
    }

    /** 按字段 type 渲染控件（input/textarea/radio/select）。 */
    private void appendControl(StringBuilder sb, FormField field, String type, String fid) {
        String required = field.required() ? " required" : "";
        String placeholder = field.placeholderText() == null ? "" : " placeholder=\"" + escape(field.placeholderText()) + "\"";
        String emptyErr = field.ifEmptyErrorMessage() == null ? "" : " data-error-empty=\"" + escape(field.ifEmptyErrorMessage()) + "\"";
        String formatErr = field.ifFormatErrorMessage() == null ? "" : " data-error-format=\"" + escape(field.ifFormatErrorMessage()) + "\"";

        switch (type) {
            case "TextArea":
                sb.append("<textarea name=\"").append(escape(fid)).append("\"").append(this.requiredA(field))
                    .append(placeholder).append(emptyErr).append(formatErr).append("></textarea>");
                break;
            case "Select": {
                sb.append("<select name=\"").append(escape(fid)).append("\"").append(this.requiredA(field))
                    .append(emptyErr).append(formatErr).append("><option value=\"\"></option>");
                for (String opt : parseOptions(field.options())) {
                    sb.append("<option value=\"").append(escape(opt)).append("\">").append(escape(opt)).append("</option>");
                }
                sb.append("</select>");
                break;
            }
            case "Radio": {
                sb.append("<span class=\"cc-form-options\">");
                for (String opt : parseOptions(field.options())) {
                    sb.append("<label class=\"cc-form-opt\"><input type=\"radio\" name=\"").append(escape(fid))
                        .append("\" value=\"").append(escape(opt)).append("\"").append(this.requiredA(field))
                        .append(emptyErr).append("> ").append(escape(opt)).append("</label>");
                }
                sb.append("</span>");
                break;
            }
            case "Checkbox":
                sb.append("<input type=\"checkbox\" name=\"").append(escape(fid)).append("\"").append(this.requiredA(field))
                    .append(emptyErr).append(formatErr).append("/>");
                break;
            default: {
                String htmlType = htmlType(type);
                sb.append("<input type=\"").append(htmlType).append("\" name=\"").append(escape(fid)).append("\"")
                    .append(this.requiredA(field)).append(placeholder).append(emptyErr).append(formatErr);
                if ("Email".equals(type)) sb.append(" maxlength=\"320\"");
                sb.append("/>");
            }
        }
    }

    /** required 属性片段（拆分避免与上面内联重复）。 */
    private String requiredA(FormField field) {
        return field.required() ? " required" : "";
    }

    /** 业务 type → HTML input type 映射。 */
    private String htmlType(String type) {
        switch (type) {
            case "Email": return "email";
            case "Phone": return "tel";
            case "Number": return "number";
            case "Date": return "date";
            case "Checkbox": return "checkbox";
            case "Radio": return "radio";
            default: return "text";
        }
    }

    /** 解析 options JSON：字符串数组 ["A","B"] 或对象数组 [{"label","value"}]；非法 → 空集合。 */
    private List<String> parseOptions(String optionsJson) {
        if (optionsJson == null || optionsJson.isBlank()) return List.of();
        try {
            JsonNode arr = mapper.readTree(optionsJson);
            if (arr == null || !arr.isArray()) return List.of();
            java.util.ArrayList<String> out = new java.util.ArrayList<>();
            for (JsonNode n : arr) {
                if (n.isTextual()) out.add(n.asText());
                else if (n.isObject()) {
                    JsonNode label = n.get("label");
                    JsonNode value = n.get("value");
                    if (label != null && !label.isNull()) out.add(label.asText());
                    else if (value != null && !value.isNull()) out.add(value.asText());
                }
            }
            return out;
        } catch (Exception e) {
            LOG.warn("form field options parse failed: {}", e.toString());
            return List.of();
        }
    }

    /** HTML 转义（属性值/文本）：& < > " '。 */
    private static String escape(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            .replace("\"", "&#34;").replace("'", "&#39;");
    }

    /** 表单是否含文件字段（决定是否 enctype=multipart/form-data）。 */
    private static boolean hasFileField(CustomForm form) {
        if (form.fields() == null) return false;
        for (FormField f : form.fields()) {
            String t = f.type() == null ? "Text" : f.type();
            if ("FileMultiple".equals(t) || "UploadFile".equals(t)) return true;
        }
        return false;
    }
}