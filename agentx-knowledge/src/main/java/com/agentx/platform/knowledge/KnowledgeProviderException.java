package com.agentx.platform.knowledge;

/**
 * Safe knowledge-provider failure. Messages are fixed platform text and never
 * include upstream response bodies, credentials or request payloads.
 */
public class KnowledgeProviderException extends RuntimeException {

    public KnowledgeProviderException(String message) {
        super(message, null, false, false);
    }
}
