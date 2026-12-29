package com.agentx.platform.knowledge.parse;

/**
 * Parser extension point. Local pure-Java parsers implement it today; remote
 * docreader/Docling/MinerU adapters can implement the same port later.
 */
public interface DocumentParser {

    ParsedDocument parse(DocumentParseInput input, KnowledgeParseLimits limits);
}
