package com.agentx.platform.core.approval;

/**
 * Optional observer around a blocking approval wait.
 *
 * <p>The core approval service calls {@link #approvalWaitStarted(String)}
 * after the durable approval row exists and before it starts polling, and
 * calls {@link #approvalWaitEnded(String)} exactly once when the wait stops
 * (decided, expired, cancelled, interrupted or failed). A host worker can use
 * these signals to stop counting a blocked run against its execution
 * concurrency.</p>
 *
 * <p>Listener calls are advisory: the approval state machine never depends on
 * them, and a listener failure must not change the approval decision. The
 * listener is invoked on the tool-invocation thread and must be thread-safe.
 * This signal is not durable and does not resume a run after a process
 * restart; the run remains {@code RUNNING} under its existing lease rules.</p>
 */
public interface ToolApprovalWaitListener {

    /**
     * Called once for each blocking wait. The approval service guarantees one
     * matching {@link #approvalWaitEnded(String)} pair per wait call.
     */
    void approvalWaitStarted(String runId);

    /**
     * Called exactly once after a wait started, in a finally block. It may run
     * on an interrupted thread if the wait was cancelled.
     */
    void approvalWaitEnded(String runId);

    static ToolApprovalWaitListener none() {
        return new ToolApprovalWaitListener() {
            @Override
            public void approvalWaitStarted(String runId) {
            }

            @Override
            public void approvalWaitEnded(String runId) {
            }
        };
    }
}
