package com.agentx.platform.server.web;

import com.agentx.platform.core.audit.ToolCallAudit;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Renders the same metadata-only audit view as the list endpoint. It never
 * adds fields beyond the public {@code ToolCallAuditView}.
 */
public final class AuditExportWriter {

    static final String CSV_HEADER =
        "runId,externalUserId,toolCallId,toolName,eventType,sequence,occurredAt\r\n";

    private AuditExportWriter() {
    }

    static byte[] csv(List<ToolCallAudit> items) {
        StringBuilder body = new StringBuilder(CSV_HEADER);
        for (ToolCallAudit item : items) {
            body.append(csvCell(item.runId())).append(',')
                .append(csvCell(item.externalUserId())).append(',')
                .append(csvCell(item.toolCallId())).append(',')
                .append(csvCell(item.toolName())).append(',')
                .append(csvCell(item.eventType())).append(',')
                .append(item.sequence()).append(',')
                .append(csvCell(item.occurredAt() == null ? null : item.occurredAt().toString()))
                .append("\r\n");
        }
        return body.toString().getBytes(StandardCharsets.UTF_8);
    }

    public static byte[] jsonl(List<ToolCallAudit> items, ObjectMapper json) {
        StringBuilder body = new StringBuilder();
        for (ToolCallAudit item : items) {
            body.append(json.writeValueAsString(ApiViews.toolCallAudit(item))).append('\n');
        }
        return body.toString().getBytes(StandardCharsets.UTF_8);
    }

    /**
     * Escapes one CSV field and neutralizes spreadsheet formula triggers.
     * Audit values such as model-supplied call ids or host-supplied user ids
     * must not become executable cells when an export is opened in a
     * spreadsheet. Textual values that begin with a trigger get an
     * apostrophe prefix; commas, quotes and line breaks are RFC 4180 quoted.
     */
    static String csvCell(String value) {
        if (value == null) {
            return "";
        }
        String safe = spreadsheetSafe(value);
        if (safe.indexOf(',') >= 0 || safe.indexOf('"') >= 0
            || safe.indexOf('\n') >= 0 || safe.indexOf('\r') >= 0) {
            return "\"" + safe.replace("\"", "\"\"") + "\"";
        }
        return safe;
    }

    private static String spreadsheetSafe(String value) {
        int index = 0;
        while (index < value.length() && Character.isWhitespace(value.charAt(index))) {
            char whitespace = value.charAt(index);
            if (whitespace == '\t' || whitespace == '\r' || whitespace == '\n') {
                return "'" + value;
            }
            index++;
        }
        if (index < value.length()) {
            char first = value.charAt(index);
            if (first == '=' || first == '+' || first == '-' || first == '@') {
                return "'" + value;
            }
        }
        return value;
    }
}
