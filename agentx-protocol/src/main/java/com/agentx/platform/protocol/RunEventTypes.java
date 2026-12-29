package com.agentx.platform.protocol;

public final class RunEventTypes {

    public static final String RUN_QUEUED = "run.queued";
    public static final String RUN_STARTED = "run.started";
    public static final String MESSAGE_DELTA = "message.delta";
    public static final String RUN_COMPLETED = "run.completed";
    public static final String RUN_FAILED = "run.failed";
    public static final String RUN_CANCELLED = "run.cancelled";
    public static final String TOOL_CALL_STARTED = "tool.call.started";
    public static final String TOOL_CALL_COMPLETED = "tool.call.completed";
    public static final String TOOL_CALL_FAILED = "tool.call.failed";
    public static final String MODEL_USAGE = "model.usage";
    public static final String MODEL_COST = "model.cost";
    public static final String APPROVAL_REQUESTED = "approval.requested";
    public static final String APPROVAL_DECIDED = "approval.decided";
    public static final String RETRIEVAL_COMPLETED = "retrieval.completed";

    private RunEventTypes() {
    }
}
