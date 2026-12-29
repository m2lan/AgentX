package com.agentx.platform.knowledge.parse;

import java.util.List;

public record ParsedDocument(
    String title,
    List<ParsedSection> sections
) {

    public ParsedDocument {
        title = title == null ? "" : title;
        sections = sections == null ? List.of() : List.copyOf(sections);
    }
}
