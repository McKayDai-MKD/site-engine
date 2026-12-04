package com.mckay.engine.mcp;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * MCP 工具注册表：收集所有 McpTool bean，按 name 索引。
 * 勿加 @Singleton——由 EngineBeans @Bean 提供（防双候选，同 LayoutService/SectionRegistryService）。
 */
public class McpToolRegistry {
    private final Map<String, McpTool> tools = new LinkedHashMap<>();

    public McpToolRegistry(List<McpTool> tools) {
        for (McpTool tool : tools) {
            this.tools.put(tool.name(), tool);
        }
    }

    /** 按名取工具；未知返回 null。 */
    public McpTool get(String name) {
        return tools.get(name);
    }

    /** 全部工具（tools/list 展示，保持注册顺序）。 */
    public Collection<McpTool> all() {
        return tools.values();
    }
}