package com.agentx.platform.core.tool;

/**
 * A platform capability that may change business state. Implementations are
 * only invoked after the platform approval gate has granted the call.
 */
public interface WriteTool {

    ToolDescriptor descriptor();

    ToolResult invoke(ToolInvocation invocation);
}
