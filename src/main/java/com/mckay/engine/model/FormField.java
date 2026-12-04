package com.mckay.engine.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** 表单字段（custom-form.fields 组件）：类型/必填/校验文案/占位/选项，驱动表单渲染与提交校验。 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record FormField(
    String name,
    String label,
    String type,
    boolean required,
    String ifEmptyErrorMessage,
    String ifFormatErrorMessage,
    String placeholderText,
    String dataFormFieldId,
    String options,
    String format
) {}