package com.agentx.platform.core.tool;

/**
 * A platform capability that may retrieve data but must not modify business
 * state. Implementations still enforce resource ownership and authorization.
 */
public interface ReadOnlyTool {

    ToolDescriptor descriptor();

    ToolResult invoke(ToolInvocation invocation);
}
