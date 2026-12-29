package com.agentx.platform.knowledge.parse;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Pure-Java parser for the six supported knowledge formats. Parsing is
 * deliberately conservative: extension and MIME must agree, every input has
 * bounded size/line/page/chunk limits, PDFs must not be encrypted, and DOCX
 * archives are checked for zip bombs and XML DOCTYPE/ENTITY declarations
 * before Apache POI sees them.
 */
public final class DefaultDocumentParser implements DocumentParser {

    private static final Pattern MARKDOWN_HEADING =
        Pattern.compile("^(#{1,6})[ \\t]+(.+?)[ \\t]*#*[ \\t]*$");
    private static final Pattern DOCX_HEADING =
        Pattern.compile("(?:heading|标题)[ \\t_\\-]*([1-9])", Pattern.CASE_INSENSITIVE);
    private static final Map<String, Set<String>> ALLOWED_MIME = Map.of(
        "md", Set.of("text/markdown", "text/x-markdown", "text/plain",
            "application/octet-stream"),
        "markdown", Set.of("text/markdown", "text/x-markdown", "text/plain",
            "application/octet-stream"),
        "txt", Set.of("text/plain", "application/octet-stream"),
        "json", Set.of("application/json", "text/json", "text/plain",
            "application/octet-stream"),
        "csv", Set.of("text/csv", "application/csv", "text/plain",
            "application/octet-stream"),
        "pdf", Set.of("application/pdf", "application/octet-stream"),
        "docx", Set.of(
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/octet-stream")
    );
    private static final int MAX_ZIP_ENTRIES = 2_000;
    private static final int MAX_XML_SCAN_BYTES = 2 * 1024 * 1024;
    private static final long RATIO_CHECK_MIN_UNCOMPRESSED_BYTES = 64 * 1024;

    private final ObjectMapper json = JsonMapper.builder().build();

    @Override
    public ParsedDocument parse(DocumentParseInput input, KnowledgeParseLimits limits) {
        if (input == null || limits == null) {
            throw new KnowledgeParseException(KnowledgeParseErrorCode.INVALID_FORMAT);
        }
        String extension = input.extension();
        if (!ALLOWED_MIME.containsKey(extension)) {
            throw new KnowledgeParseException(KnowledgeParseErrorCode.UNSUPPORTED_MEDIA);
        }
        if (!ALLOWED_MIME.get(extension).contains(input.mimeType())) {
            throw new KnowledgeParseException(KnowledgeParseErrorCode.UNSUPPORTED_MEDIA);
        }
        byte[] content = input.content();
        if (content.length == 0) {
            throw new KnowledgeParseException(KnowledgeParseErrorCode.MALFORMED);
        }
        if (content.length > limits.maxFileBytes()) {
            throw new KnowledgeParseException(KnowledgeParseErrorCode.TOO_LARGE);
        }
        try {
            ParsedDocument parsed = switch (extension) {
                case "md", "markdown" -> parseMarkdown(input, limits);
                case "txt" -> parseText(input, limits);
                case "json" -> parseJson(input, limits);
                case "csv" -> parseCsv(input, limits);
                case "pdf" -> parsePdf(content, limits);
                case "docx" -> parseDocx(content, limits);
                default -> throw new KnowledgeParseException(
                    KnowledgeParseErrorCode.UNSUPPORTED_MEDIA);
            };
            if (parsed.sections().isEmpty()) {
                throw new KnowledgeParseException(KnowledgeParseErrorCode.MALFORMED);
            }
            return parsed;
        } catch (KnowledgeParseException safe) {
            throw safe;
        } catch (RuntimeException failure) {
            throw new KnowledgeParseException(KnowledgeParseErrorCode.MALFORMED);
        }
    }

    private ParsedDocument parseText(DocumentParseInput input, KnowledgeParseLimits limits) {
        String text = decode(input.content(), limits);
        checkLineCount(text, limits);
        int lines = lineCount(text);
        return new ParsedDocument(input.filename(), List.of(
            new ParsedSection("", "line:1-" + Math.max(1, lines), text)));
    }

    private ParsedDocument parseMarkdown(
        DocumentParseInput input,
        KnowledgeParseLimits limits
    ) {
        String text = decode(input.content(), limits);
        String[] lines = text.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        if (lines.length > limits.maxLines()) {
            throw new KnowledgeParseException(KnowledgeParseErrorCode.TOO_MANY_LINES);
        }
        List<ParsedSection> sections = new ArrayList<>();
        List<Heading> headings = new ArrayList<>();
        StringBuilder body = new StringBuilder();
        int sectionStart = 1;
        for (int i = 0; i < lines.length; i++) {
            int lineNumber = i + 1;
            Matcher matcher = MARKDOWN_HEADING.matcher(lines[i]);
            if (matcher.matches()) {
                addSection(sections, headings, body, sectionStart, lineNumber - 1);
                body.setLength(0);
                int level = matcher.group(1).length();
                String title = matcher.group(2).strip();
                headings.removeIf(heading -> heading.level() >= level);
                headings.add(new Heading(level, title));
                sectionStart = lineNumber;
                continue;
            }
            if (body.length() > 0) {
                body.append('\n');
            }
            body.append(lines[i]);
        }
        addSection(sections, headings, body, sectionStart, lines.length);
        return new ParsedDocument(input.filename(), sections);
    }

    private static void addSection(
        List<ParsedSection> sections,
        List<Heading> headings,
        StringBuilder body,
        int startLine,
        int endLine
    ) {
        String sectionText = body.toString().strip();
        if (sectionText.isEmpty()) {
            return;
        }
        String headingPath = String.join(" > ",
            headings.stream().map(Heading::title).toList());
        sections.add(new ParsedSection(
            headingPath,
            "line:" + startLine + "-" + Math.max(startLine, endLine),
            sectionText));
    }

    private ParsedDocument parseJson(DocumentParseInput input, KnowledgeParseLimits limits) {
        String text = decode(input.content(), limits);
        checkLineCount(text, limits);
        JsonNode root;
        try {
            root = json.readTree(text);
        } catch (RuntimeException malformed) {
            throw new KnowledgeParseException(KnowledgeParseErrorCode.MALFORMED);
        }
        if (root == null || root.isMissingNode()) {
            throw new KnowledgeParseException(KnowledgeParseErrorCode.MALFORMED);
        }
        List<String> lines = new ArrayList<>();
        flatten(root, "$", lines, 0, limits);
        if (lines.isEmpty()) {
            throw new KnowledgeParseException(KnowledgeParseErrorCode.MALFORMED);
        }
        if (lines.size() > limits.maxLines()) {
            throw new KnowledgeParseException(KnowledgeParseErrorCode.TOO_MANY_LINES);
        }
        List<ParsedSection> sections = new ArrayList<>();
        for (int start = 0; start < lines.size(); start += 40) {
            int end = Math.min(lines.size(), start + 40);
            sections.add(new ParsedSection(
                "",
                "json:" + (start + 1) + "-" + end,
                String.join("\n", lines.subList(start, end))));
        }
        return new ParsedDocument(input.filename(), sections);
    }

    private void flatten(
        JsonNode node,
        String path,
        List<String> lines,
        int depth,
        KnowledgeParseLimits limits
    ) {
        if (depth > 50 || lines.size() > limits.maxLines()) {
            throw new KnowledgeParseException(KnowledgeParseErrorCode.MALFORMED);
        }
        if (node.isObject()) {
            if (node.isEmpty()) {
                lines.add(path + ": {}");
                return;
            }
            for (var field : node.properties()) {
                flatten(field.getValue(), path + "." + field.getKey(),
                    lines, depth + 1, limits);
            }
        } else if (node.isArray()) {
            if (node.isEmpty()) {
                lines.add(path + ": []");
                return;
            }
            for (int i = 0; i < node.size(); i++) {
                flatten(node.get(i), path + "[" + i + "]", lines, depth + 1, limits);
            }
        } else {
            String value = node.isTextual() ? node.asText() : node.toString();
            lines.add(path + ": " + value);
        }
    }

    private ParsedDocument parseCsv(DocumentParseInput input, KnowledgeParseLimits limits) {
        String text = decode(input.content(), limits);
        checkLineCount(text, limits);
        List<List<String>> rows = csvRows(text);
        if (rows.isEmpty() || rows.get(0).isEmpty()) {
            throw new KnowledgeParseException(KnowledgeParseErrorCode.MALFORMED);
        }
        List<String> header = rows.get(0);
        if (header.size() > 500) {
            throw new KnowledgeParseException(KnowledgeParseErrorCode.MALFORMED);
        }
        List<ParsedSection> sections = new ArrayList<>();
        String headerLine = String.join(" | ", header);
        if (rows.size() == 1) {
            sections.add(new ParsedSection("", "row:1-1", headerLine));
            return new ParsedDocument(input.filename(), sections);
        }
        for (int start = 1; start < rows.size(); start += 20) {
            int end = Math.min(rows.size(), start + 20);
            StringBuilder section = new StringBuilder(headerLine);
            for (int rowIndex = start; rowIndex < end; rowIndex++) {
                List<String> row = rows.get(rowIndex);
                section.append('\n');
                for (int column = 0; column < header.size(); column++) {
                    if (column > 0) {
                        section.append(" | ");
                    }
                    section.append(header.get(column)).append(": ")
                        .append(column < row.size() ? row.get(column) : "");
                }
            }
            sections.add(new ParsedSection(
                "", "row:" + (start + 1) + "-" + end, section.toString()));
        }
        return new ParsedDocument(input.filename(), sections);
    }

    private List<List<String>> csvRows(String text) {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        field.append('"');
                        i++;
                    } else {
                        quoted = false;
                    }
                } else {
                    field.append(c);
                }
            } else if (c == '"') {
                quoted = true;
            } else if (c == ',') {
                row.add(field.toString());
                field.setLength(0);
            } else if (c == '\n' || c == '\r') {
                if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                    i++;
                }
                row.add(field.toString());
                field.setLength(0);
                if (!(row.size() == 1 && row.get(0).isEmpty())) {
                    rows.add(List.copyOf(row));
                }
                row.clear();
            } else {
                field.append(c);
            }
        }
        if (quoted) {
            throw new KnowledgeParseException(KnowledgeParseErrorCode.MALFORMED);
        }
        if (field.length() > 0 || !row.isEmpty()) {
            row.add(field.toString());
            rows.add(List.copyOf(row));
        }
        return rows;
    }

    private ParsedDocument parsePdf(byte[] content, KnowledgeParseLimits limits) {
        PDDocument document = null;
        try {
            document = PDDocument.load(content);
            if (document.isEncrypted()) {
                throw new KnowledgeParseException(KnowledgeParseErrorCode.ENCRYPTED);
            }
            if (document.getNumberOfPages() > limits.maxPages()) {
                throw new KnowledgeParseException(KnowledgeParseErrorCode.TOO_MANY_PAGES);
            }
            List<ParsedSection> sections = new ArrayList<>();
            int lines = 0;
            int chars = 0;
            PDFTextStripper stripper = new PDFTextStripper();
            for (int page = 1; page <= document.getNumberOfPages(); page++) {
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                String pageText = stripper.getText(document).strip();
                if (pageText.isEmpty()) {
                    continue;
                }
                lines += lineCount(pageText);
                chars += pageText.length();
                if (lines > limits.maxLines()) {
                    throw new KnowledgeParseException(KnowledgeParseErrorCode.TOO_MANY_LINES);
                }
                if (chars > limits.maxTextChars()) {
                    throw new KnowledgeParseException(KnowledgeParseErrorCode.TOO_LARGE);
                }
                sections.add(new ParsedSection("", "page:" + page, pageText));
            }
            return new ParsedDocument("", sections);
        } catch (KnowledgeParseException safe) {
            throw safe;
        } catch (InvalidPasswordException encrypted) {
            throw new KnowledgeParseException(KnowledgeParseErrorCode.ENCRYPTED);
        } catch (IOException | RuntimeException failure) {
            throw new KnowledgeParseException(KnowledgeParseErrorCode.MALFORMED);
        } finally {
            if (document != null) {
                try {
                    document.close();
                } catch (IOException ignored) {
                    // Closing a read-only parsed document cannot affect results.
                }
            }
        }
    }

    private ParsedDocument parseDocx(byte[] content, KnowledgeParseLimits limits) {
        verifyZip(content, limits);
        try (XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(content))) {
            List<ParsedSection> sections = new ArrayList<>();
            List<Heading> headings = new ArrayList<>();
            StringBuilder body = new StringBuilder();
            int paragraphCount = 0;
            int tableCount = 0;
            int lines = 0;
            int chars = 0;
            for (IBodyElement element : document.getBodyElements()) {
                if (element instanceof XWPFParagraph paragraph) {
                    paragraphCount++;
                    lines += 1;
                    if (lines > limits.maxLines()) {
                        throw new KnowledgeParseException(KnowledgeParseErrorCode.TOO_MANY_LINES);
                    }
                    int level = headingLevel(paragraph.getStyle());
                    String text = paragraph.getText() == null ? "" : paragraph.getText().strip();
                    if (level > 0 && !text.isEmpty()) {
                        flushSection(sections, headings, body,
                            "paragraph:" + paragraphCount + "-" + paragraphCount);
                        body.setLength(0);
                        headings.removeIf(heading -> heading.level() >= level);
                        headings.add(new Heading(level, text));
                    } else if (!text.isEmpty()) {
                        if (body.length() > 0) {
                            body.append('\n');
                        }
                        body.append(text);
                        chars += text.length();
                    }
                } else if (element instanceof XWPFTable table) {
                    flushSection(sections, headings, body,
                        "paragraph:" + Math.max(1, paragraphCount)
                            + "-" + Math.max(1, paragraphCount));
                    body.setLength(0);
                    tableCount++;
                    StringBuilder tableText = new StringBuilder();
                    int rowCount = 0;
                    for (XWPFTableRow row : table.getRows()) {
                        rowCount++;
                        lines++;
                        if (lines > limits.maxLines()) {
                            throw new KnowledgeParseException(
                                KnowledgeParseErrorCode.TOO_MANY_LINES);
                        }
                        if (tableText.length() > 0) {
                            tableText.append('\n');
                        }
                        List<String> cells = new ArrayList<>();
                        for (XWPFTableCell cell : row.getTableCells()) {
                            cells.add(cell.getText().replace('\n', ' '));
                        }
                        tableText.append(String.join(" | ", cells));
                    }
                    chars += tableText.length();
                    if (tableText.length() > 0) {
                        sections.add(new ParsedSection(
                            String.join(" > ", headings.stream().map(Heading::title).toList()),
                            "table:" + tableCount + "!1-" + Math.max(1, rowCount),
                            tableText.toString()));
                    }
                }
                if (chars > limits.maxTextChars()) {
                    throw new KnowledgeParseException(KnowledgeParseErrorCode.TOO_LARGE);
                }
            }
            flushSection(sections, headings, body,
                "paragraph:1-" + Math.max(1, paragraphCount));
            return new ParsedDocument("", sections);
        } catch (KnowledgeParseException safe) {
            throw safe;
        } catch (IOException | RuntimeException failure) {
            throw new KnowledgeParseException(KnowledgeParseErrorCode.MALFORMED);
        }
    }

    private static void flushSection(
        List<ParsedSection> sections,
        List<Heading> headings,
        StringBuilder body,
        String locator
    ) {
        String text = body.toString().strip();
        if (!text.isEmpty()) {
            sections.add(new ParsedSection(
                String.join(" > ", headings.stream().map(Heading::title).toList()),
                locator, text));
        }
    }

    private static int headingLevel(String style) {
        if (style == null || style.isBlank()) {
            return 0;
        }
        Matcher matcher = DOCX_HEADING.matcher(style);
        return matcher.find() ? Integer.parseInt(matcher.group(1)) : 0;
    }

    private void verifyZip(byte[] content, KnowledgeParseLimits limits) {
        long total = 0;
        int entries = 0;
        long sourceBytes = Math.max(1, content.length);
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(content))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                entries++;
                if (entries > MAX_ZIP_ENTRIES) {
                    throw new KnowledgeParseException(KnowledgeParseErrorCode.ZIP_BOMB);
                }
                String name = entry.getName();
                if (name.startsWith("/") || name.startsWith("\\")
                    || name.contains("../") || name.contains("..\\")) {
                    throw new KnowledgeParseException(KnowledgeParseErrorCode.MALFORMED);
                }
                if (entry.isDirectory()) {
                    continue;
                }
                String lower = name.toLowerCase(Locale.ROOT);
                boolean xml = lower.endsWith(".xml") || lower.endsWith(".rels");
                ByteArrayOutputStream scanned = xml ? new ByteArrayOutputStream() : null;
                byte[] buffer = new byte[8192];
                int read;
                while ((read = zip.read(buffer)) != -1) {
                    total += read;
                    if (total > limits.maxZipUncompressedBytes()) {
                        throw new KnowledgeParseException(KnowledgeParseErrorCode.ZIP_BOMB);
                    }
                    if (scanned != null && scanned.size() < MAX_XML_SCAN_BYTES) {
                        int remaining = MAX_XML_SCAN_BYTES - scanned.size();
                        scanned.write(buffer, 0, Math.min(read, remaining));
                    }
                }
                if (scanned != null) {
                    String xmlText = scanned.toString(StandardCharsets.UTF_8)
                        .toUpperCase(Locale.ROOT);
                    if (xmlText.contains("<!DOCTYPE") || xmlText.contains("<!ENTITY")) {
                        throw new KnowledgeParseException(
                            KnowledgeParseErrorCode.MALFORMED);
                    }
                }
            }
            if (total > limits.maxZipUncompressedBytes()
                || (total > RATIO_CHECK_MIN_UNCOMPRESSED_BYTES
                    && total * 100 > sourceBytes * limits.maxZipRatioPercent())) {
                throw new KnowledgeParseException(KnowledgeParseErrorCode.ZIP_BOMB);
            }
        } catch (KnowledgeParseException safe) {
            throw safe;
        } catch (IOException | RuntimeException failure) {
            throw new KnowledgeParseException(KnowledgeParseErrorCode.MALFORMED);
        }
    }

    private String decode(byte[] content, KnowledgeParseLimits limits) {
        if (content.length > limits.maxFileBytes()) {
            throw new KnowledgeParseException(KnowledgeParseErrorCode.TOO_LARGE);
        }
        String text = new String(content, StandardCharsets.UTF_8)
            .replace("\u0000", "")
            .replace("\r\n", "\n")
            .replace('\r', '\n');
        if (text.length() > limits.maxTextChars()) {
            throw new KnowledgeParseException(KnowledgeParseErrorCode.TOO_LARGE);
        }
        return text;
    }

    private static void checkLineCount(String text, KnowledgeParseLimits limits) {
        if (lineCount(text) > limits.maxLines()) {
            throw new KnowledgeParseException(KnowledgeParseErrorCode.TOO_MANY_LINES);
        }
    }

    private static int lineCount(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        return text.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1).length;
    }

    private record Heading(int level, String title) {
    }
}
