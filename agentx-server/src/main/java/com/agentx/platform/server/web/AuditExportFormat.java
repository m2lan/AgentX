package com.agentx.platform.server.web;

import com.agentx.platform.core.error.PlatformException;

/**
 * Supported wire formats for the scoped tool-call audit export. The format is
 * a representation choice only; all authorization happens before rendering.
 */
enum AuditExportFormat {

    CSV("csv", "text/csv;charset=UTF-8", "agentx-tool-call-audit.csv"),
    JSONL("jsonl", "application/x-ndjson;charset=UTF-8", "agentx-tool-call-audit.jsonl");

    private final String parameter;
    private final String contentType;
    private final String filename;

    AuditExportFormat(String parameter, String contentType, String filename) {
        this.parameter = parameter;
        this.contentType = contentType;
        this.filename = filename;
    }

    static AuditExportFormat parse(String value) {
        if (value == null) {
            return CSV;
        }
        for (AuditExportFormat format : values()) {
            if (format.parameter.equals(value)) {
                return format;
            }
        }
        throw PlatformException.invalid("format must be csv or jsonl");
    }

    String contentType() {
        return contentType;
    }

    String filename() {
        return filename;
    }
}
