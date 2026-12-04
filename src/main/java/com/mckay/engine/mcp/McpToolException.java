package com.mckay.engine.mcp;

/** MCP JSON-RPC 层错误：携带标准错误码（如未知工具 -32602、内部 -32603）。 */
public class McpToolException extends RuntimeException {
    private final int code;

    public McpToolException(int code, String message) {
        super(message);
        this.code = code;
    }

    public int code() {
        return code;
    }
}