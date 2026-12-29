package com.agentx.platform.knowledge.parse;

import java.util.Locale;
import java.util.Objects;

public record DocumentParseInput(
    String filename,
    String mimeType,
    byte[] content
) {

    public DocumentParseInput {
        Objects.requireNonNull(filename, "filename");
        mimeType = mimeType == null ? "" : mimeType.strip().toLowerCase(Locale.ROOT);
        content = content == null ? new byte[0] : content.clone();
    }

    @Override
    public byte[] content() {
        return content.clone();
    }

    public String extension() {
        String normalized = filename.replace('\\', '/');
        String base = normalized.substring(normalized.lastIndexOf('/') + 1);
        int dot = base.lastIndexOf('.');
        return dot < 0 ? "" : base.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
}
