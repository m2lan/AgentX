package com.agentx.platform.core.run;

import com.agentx.platform.protocol.RunEvent;

import java.util.List;

/**
 * One filtered run-event page and the sequence to pass as {@code after} for
 * the next page. {@code nextAfter} is null when the page is not truncated.
 */
public record RunEventPage(List<RunEvent> items, Long nextAfter) {
}
