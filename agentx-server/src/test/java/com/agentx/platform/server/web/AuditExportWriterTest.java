package com.agentx.platform.server.web;

import com.agentx.platform.core.audit.ToolCallAudit;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AuditExportWriterTest {

    private static final Instant TIME = Instant.parse("2026-12-24T08:00:00Z");

    @Test
    void csvContainsOnlyThePublicAuditColumnsAndNeutralizesFormulas() {
        List<ToolCallAudit> items = List.of(
            new ToolCallAudit("run_1", "alice", "=1+1", "lookup_customer",
                "tool.call.started", 12, TIME),
            new ToolCallAudit("run_2", "bob, \"ops\"", "call_2", "create_note",
                "tool.call.completed", 7, TIME)
        );

        String csv = new String(AuditExportWriter.csv(items), StandardCharsets.UTF_8);
        String[] lines = csv.split("\r\n", -1);

        assertEquals("runId,externalUserId,toolCallId,toolName,eventType,sequence,occurredAt",
            lines[0]);
        assertEquals(
            "run_1,alice,'=1+1,lookup_customer,tool.call.started,12,2026-12-24T08:00:00Z",
            lines[1]);
        assertEquals(
            "run_2,\"bob, \"\"ops\"\"\",call_2,create_note,tool.call.completed,7,"
                + "2026-12-24T08:00:00Z",
            lines[2]);
        assertEquals("", lines[3]);
        assertEquals(4, lines.length);
        assertEquals(AuditExportWriter.CSV_HEADER, lines[0] + "\r\n");
    }

    @Test
    void csvCellNeutralizesSpreadsheetTriggersAndQuotesStructuredValues() {
        assertEquals("'=1+1", AuditExportWriter.csvCell("=1+1"));
        assertEquals("'+SUM(A1)", AuditExportWriter.csvCell("+SUM(A1)"));
        assertEquals("'-1", AuditExportWriter.csvCell("-1"));
        assertEquals("'@cmd", AuditExportWriter.csvCell("@cmd"));
        assertEquals("'\ttext", AuditExportWriter.csvCell("\ttext"));
        assertEquals("\"'\rtext\"", AuditExportWriter.csvCell("\rtext"));
        assertEquals("'  =1+1", AuditExportWriter.csvCell("  =1+1"));
        assertEquals("plain", AuditExportWriter.csvCell("plain"));
        assertEquals("\"a,b\"", AuditExportWriter.csvCell("a,b"));
        assertEquals("\"a\"\"b\"", AuditExportWriter.csvCell("a\"b"));
        assertEquals("\"line1\nline2\"", AuditExportWriter.csvCell("line1\nline2"));
        assertEquals("", AuditExportWriter.csvCell(null));
    }
}
