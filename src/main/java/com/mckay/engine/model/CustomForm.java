package com.mckay.engine.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/** 自定义表单（custom-form 集合，BUSINESS 段）：表单定义 + 字段列表，供引擎渲染为表单 HTML。 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record CustomForm(
    String documentId,
    String slug,
    String dataFormId,
    String submitButtonText,
    String submittedSuccessMessage,
    String site,
    List<FormField> fields,
    String mailTemplate,
    String mailTo
) {
    public CustomForm {
        fields = fields == null ? List.of() : fields;
    }
}