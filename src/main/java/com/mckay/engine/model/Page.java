package com.mckay.engine.model;
import com.mckay.engine.datasource.DataSource;
import java.util.List;
import java.util.Map;
public record Page(String documentId, String slug, String pageTemplateCode,
                   List<DataSource> dataSources, Map<String, Object> variables) {}