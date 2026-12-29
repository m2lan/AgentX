package com.agentx.platform.knowledge.parse;

/**
 * A logical section with its heading path and source locator. Chunking starts
 * from these sections so headings and page/line/table positions are preserved.
 */
public record ParsedSection(
    String headingPath,
    String locator,
    String text
) {

    public ParsedSection {
        headingPath = headingPath == null ? "" : headingPath;
        locator = locator == null ? "" : locator;
        text = text == null ? "" : text;
    }
}
