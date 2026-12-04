package com.mckay.engine.datasource;

import java.util.Map;

/**
 * §6.4 预览覆盖描述：按 referenceIdentitySymbol 覆盖 DataSource 结果（DataSource 编辑 UI 预览）。
 *
 * mode 语义：
 * - {@code value}（或 null/missing）：直接使用 {@code value} 作为绑定到 symbol 的变量值（字面覆盖）。
 * - {@code pick}：从 DataSource 全量结果中挑 documentId 匹配的条目（COLLECTION 返回单元素 List）。
 * - {@code latest}：取 DataSource 全量结果的前 {@code limit} 条（缺省 1）。
 * - {@code random}：从 DataSource 全量结果随机抽 {@code limit} 条（缺省 1）。
 *
 * 构造自 JSON（controller/MCP 解析）：{ mode, value?, documentId?, limit? }。
 */
public record DataSourceOverride(String mode, Object value, String documentId, Integer limit) {

    /** 字面覆盖：直接作为 DataSource 变量值。 */
    public static DataSourceOverride literal(Object value) {
        return new DataSourceOverride("value", value, null, null);
    }

    /** 从 JSON map（§6.4 descriptor）构造；无 mode → 整个 map 视为字面值。 */
    public static DataSourceOverride fromMap(Map<String, Object> m) {
        Object modeObj = m.get("mode");
        if (modeObj == null) {
            return literal(m); // 无 mode → 字面覆盖（整个 map 作为变量值）
        }
        String mode = String.valueOf(modeObj);
        Object value = m.get("value");
        String documentId = m.get("documentId") == null ? null : String.valueOf(m.get("documentId"));
        Integer limit = m.get("limit") == null ? null : ((Number) m.get("limit")).intValue();
        return new DataSourceOverride(mode, value, documentId, limit);
    }
}