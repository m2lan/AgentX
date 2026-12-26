package com.agentx.platform.protocol;

/**
 * One firing aggregate threshold. Contains only a rule name and counts.
 */
public record RuntimeAlertRuleView(String name, long value, long threshold) {
}
