package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.event.RunEventNotifier;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Shared run-event insertion used inside transactions that already hold the
 * run row lock via a conditional UPDATE on agentx_run. Holding that row lock
 * serializes concurrent MAX(sequence) computation across worker deltas and
 * approval API transitions without SELECT ... FOR UPDATE.
 */
final class JdbcRunEvents {

    private static final TypeReference<Map<String, Object>> DATA_TYPE = new TypeReference<>() {
    };

    private JdbcRunEvents() {
    }

    static void append(
        JdbcTemplate jdbc,
        ObjectMapper json,
        RunEventNotifier notifier,
        String runId,
        String type,
        Instant occurredAt,
        String text,
        String error,
        Map<String, Object> data
    ) {
        Long sequence = jdbc.queryForObject(
            "SELECT COALESCE(MAX(sequence), 0) + 1 FROM agentx_run_event WHERE run_id = ?",
            Long.class,
            runId
        );
        jdbc.update(
            """
                INSERT INTO agentx_run_event
                    (run_id, sequence, type, occurred_at, text, error, data_json)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """,
            runId, sequence, type, JdbcValues.timestamp(occurredAt), text, error, writeData(json, data)
        );
        hintSubscribers(notifier, runId);
    }

    /**
     * Appends a public approval lifecycle event. Only identifiers, tool name
     * and lowercase status are allowed in the public payload.
     */
    static void appendApproval(
        JdbcTemplate jdbc,
        ObjectMapper json,
        RunEventNotifier notifier,
        String runId,
        String eventType,
        String approvalId,
        String toolCallId,
        String toolName,
        String status,
        Instant occurredAt
    ) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("approvalId", approvalId);
        data.put("toolCallId", toolCallId);
        data.put("toolName", toolName);
        data.put("status", status);
        append(jdbc, json, notifier, runId, eventType, occurredAt, null, null, data);
    }

    /**
     * Emits the wake-up hint inside the event transaction. A hint is never
     * allowed to break the event insert, so even a misbehaving custom port is
     * contained here; transactional PostgreSQL delivery happens on commit.
     */
    private static void hintSubscribers(RunEventNotifier notifier, String runId) {
        if (notifier == null) {
            return;
        }
        try {
            notifier.runEventAppended(runId);
        } catch (RuntimeException ignored) {
            // Polling remains authoritative when the hint cannot be delivered.
        }
    }

    private static String writeData(ObjectMapper json, Map<String, Object> data) {
        if (data == null) {
            return null;
        }
        try {
            return json.writeValueAsString(data);
        } catch (Exception e) {
            throw new IllegalStateException("Run event data is not JSON-serializable", e);
        }
    }

    static Map<String, Object> readData(ObjectMapper json, String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return json.readValue(value, DATA_TYPE);
        } catch (Exception e) {
            throw new IllegalStateException("Stored run event data is not valid JSON", e);
        }
    }
}
