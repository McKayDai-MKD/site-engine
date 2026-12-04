package com.mckay.engine.model;

import com.mckay.engine.datasource.DataSource;

import java.util.List;

/** 整页布局（page-layout 集合）：完整 HTML 骨架模板 + 该布局绑定的数据源。 */
public record PageLayout(
    String documentId,
    String name,
    String locale,
    boolean isDefault,
    String templateCode,
    List<DataSource> dataSources
) {
    public PageLayout {
        dataSources = dataSources == null ? List.of() : dataSources;
    }
}