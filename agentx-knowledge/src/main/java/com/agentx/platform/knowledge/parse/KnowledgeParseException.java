package com.agentx.platform.knowledge.parse;

/**
 * Safe parse failure carrying only a fixed code. The message is safe for
 * persistence and logs and never contains source document text.
 */
public final class KnowledgeParseException extends RuntimeException {

    private final KnowledgeParseErrorCode code;

    public KnowledgeParseException(KnowledgeParseErrorCode code) {
        super(code.name(), null, false, false);
        this.code = code;
    }

    public KnowledgeParseErrorCode code() {
        return code;
    }
}
