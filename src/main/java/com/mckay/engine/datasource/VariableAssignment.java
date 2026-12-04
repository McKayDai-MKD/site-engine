package com.mckay.engine.datasource;

/**
 * 内嵌变量赋值（tech.variable-assign）：数据源执行前把 valueExpression 计算出的值绑定到 key，
 * 写入 render/variables 上下文，供后续数据源 filter / Liquid 引用。
 *
 * valueExpression 语义（DataSourceExecutor.applyVariableAssignments）：
 * - 含点分路径（如 {@code product.Category}）→ 穿透 renderContext 取变量值；不可解析 → 跳过（fail-soft）。
 * - 无点分 → 字面值（数字串转 Integer，否则 String）。
 */
public record VariableAssignment(String key, String valueExpression) {}