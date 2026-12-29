package com.agentx.platform.knowledge.parse;

/**
 * Fixed safe error codes persisted for failed document ingestion. Raw parser
 * exceptions, stack traces and document text are never stored.
 */
public enum KnowledgeParseErrorCode {
    UNSUPPORTED_MEDIA,
    INVALID_FORMAT,
    TOO_LARGE,
    TOO_MANY_PAGES,
    TOO_MANY_LINES,
    TOO_MANY_CHUNKS,
    ENCRYPTED,
    ZIP_BOMB,
    MALFORMED,
    PARSE_FAILED
}
