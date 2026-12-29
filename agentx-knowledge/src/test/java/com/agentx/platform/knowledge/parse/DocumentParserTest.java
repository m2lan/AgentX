package com.agentx.platform.knowledge.parse;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DocumentParserTest {

    private final DefaultDocumentParser parser = new DefaultDocumentParser();
    private final KnowledgeParseLimits limits = KnowledgeParseLimits.defaults();

    @Test
    void markdownKeepsChineseHeadingTreeAndLineLocators() {
        String markdown = """
            # 订单手册

            订单状态包括待支付和已完成。

            ## 查询状态

            可通过订单号查询状态。

            ### 接口

            GET /orders/{id}
            """;

        ParsedDocument parsed = parse("manual.md", "text/markdown", markdown);

        assertEquals(3, parsed.sections().size());
        assertEquals("订单手册", parsed.sections().get(0).headingPath());
        assertEquals("订单手册 > 查询状态", parsed.sections().get(1).headingPath());
        assertEquals("订单手册 > 查询状态 > 接口", parsed.sections().get(2).headingPath());
        assertTrue(parsed.sections().get(2).locator().startsWith("line:"));
        assertTrue(parsed.sections().get(2).text().contains("GET /orders/{id}"));
    }

    @Test
    void csvPreservesHeaderAndLocatorForQuotedFields() {
        String csv = "订单号,金额,备注\r\nA-1,10,\"含,逗号\"\r\nA-2,20,\"say \"\"hi\"\"\"\r\n";

        ParsedDocument parsed = parse("orders.csv", "text/csv", csv);

        assertEquals(1, parsed.sections().size());
        String text = parsed.sections().get(0).text();
        assertTrue(text.contains("订单号 | 金额 | 备注"));
        assertTrue(text.contains("订单号: A-1 | 金额: 10 | 备注: 含,逗号"));
        assertTrue(text.contains("A-2"));
        assertEquals("row:2-3", parsed.sections().get(0).locator());
    }

    @Test
    void jsonTxtAndMimeValidationAreBounded() {
        ParsedDocument json = parse("config.json", "application/json",
            "{\"orders\":[{\"id\":42,\"status\":\"ready\"}]}");
        assertTrue(json.sections().get(0).text().contains("$.orders[0].id: 42"));

        ParsedDocument text = parse("notes.txt", "text/plain", "line one\nline two");
        assertEquals("line:1-2", text.sections().get(0).locator());

        KnowledgeParseException mismatch = assertThrows(KnowledgeParseException.class,
            () -> parse("manual.md", "application/pdf", "# heading"));
        assertEquals(KnowledgeParseErrorCode.UNSUPPORTED_MEDIA, mismatch.code());
        KnowledgeParseException tooLarge = assertThrows(KnowledgeParseException.class,
            () -> parser.parse(
                new DocumentParseInput("notes.txt", "text/plain",
                    "01234567890".getBytes(StandardCharsets.UTF_8)),
                new KnowledgeParseLimits(10, 100, 100, 100, 100, 1000, 1000)));
        assertEquals(KnowledgeParseErrorCode.TOO_LARGE, tooLarge.code());
        assertFalse(tooLarge.getMessage().contains("01234567890"));
    }

    @Test
    void pdfExtractsPagesAndRejectsEncryptedOrMalformedDocuments() throws Exception {
        byte[] pdf = pdf("Order status page", false);

        ParsedDocument parsed = parser.parse(
            new DocumentParseInput("orders.pdf", "application/pdf", pdf), limits);
        assertEquals("page:1", parsed.sections().get(0).locator());
        assertTrue(parsed.sections().get(0).text().contains("Order status"));

        byte[] encrypted = pdf("Secret", true);
        KnowledgeParseException protectedPdf = assertThrows(
            KnowledgeParseException.class, () -> parser.parse(
                new DocumentParseInput("secret.pdf", "application/pdf", encrypted), limits));
        assertEquals(KnowledgeParseErrorCode.ENCRYPTED, protectedPdf.code());

        KnowledgeParseException broken = assertThrows(KnowledgeParseException.class,
            () -> parser.parse(
                new DocumentParseInput("broken.pdf", "application/pdf",
                    "not a pdf".getBytes(StandardCharsets.UTF_8)), limits));
        assertEquals(KnowledgeParseErrorCode.MALFORMED, broken.code());
    }

    @Test
    void docxExtractsHeadingAndTableAndRejectsXxeAndZipBombs() throws Exception {
        byte[] docx = docx();

        ParsedDocument parsed = parser.parse(
            new DocumentParseInput("manual.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                docx), limits);
        assertTrue(parsed.sections().stream().anyMatch(section ->
            section.headingPath().equals("订单总览")
                && section.text().contains("订单状态")));
        assertTrue(parsed.sections().stream().anyMatch(section ->
            section.locator().startsWith("table:1!1-")));

        byte[] xxe = zip(Map.of(
            "[Content_Types].xml", "<Types/>",
            "word/document.xml",
            "<!DOCTYPE foo [<!ENTITY xxe SYSTEM \"file:///windows/win.ini\">]>"
                + "<w:document xmlns:w=\"ns\"><w:body><w:p><w:r><w:t>&xxe;</w:t>"
                + "</w:r></w:p></w:body></w:document>"));
        KnowledgeParseException xxeFailure = assertThrows(
            KnowledgeParseException.class, () -> parser.parse(
                new DocumentParseInput("xxe.docx",
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                    xxe), limits));
        assertEquals(KnowledgeParseErrorCode.MALFORMED, xxeFailure.code());
        assertFalse(xxeFailure.getMessage().contains("win.ini"));

        byte[] bomb = zip(Map.of(
            "word/document.xml", "A".repeat(200_000)));
        KnowledgeParseLimits tightZip = new KnowledgeParseLimits(
            10 * 1024 * 1024, 100, 100_000, 2000, 10,
            100L * 1024 * 1024, 1_000_000);
        KnowledgeParseException bombFailure = assertThrows(
            KnowledgeParseException.class, () -> parser.parse(
                new DocumentParseInput("bomb.docx",
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                    bomb), tightZip));
        assertEquals(KnowledgeParseErrorCode.ZIP_BOMB, bombFailure.code());
    }

    private ParsedDocument parse(String name, String mime, String text) {
        return parser.parse(
            new DocumentParseInput(name, mime, text.getBytes(StandardCharsets.UTF_8)),
            limits);
    }

    private static byte[] pdf(String text, boolean encrypted) throws IOException {
        try (PDDocument document = new PDDocument();
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            document.addPage(page);
            try (PDPageContentStream content = new PDPageContentStream(document, page)) {
                content.beginText();
                content.setFont(PDType1Font.HELVETICA, 12);
                content.newLineAtOffset(72, 700);
                content.showText(text);
                content.endText();
            }
            if (encrypted) {
                AccessPermission permission = new AccessPermission();
                permission.setCanPrint(false);
                StandardProtectionPolicy policy =
                    new StandardProtectionPolicy("synthetic-owner", "synthetic-user", permission);
                policy.setEncryptionKeyLength(128);
                document.protect(policy);
            }
            document.save(output);
            return output.toByteArray();
        }
    }

    private static byte[] docx() throws IOException {
        try (XWPFDocument document = new XWPFDocument();
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            XWPFParagraph heading = document.createParagraph();
            heading.setStyle("Heading1");
            heading.createRun().setText("订单总览");
            document.createParagraph().createRun()
                .setText("订单状态包括待支付和已完成。");
            XWPFTable table = document.createTable(2, 2);
            table.getRow(0).getCell(0).setText("订单号");
            table.getRow(0).getCell(1).setText("状态");
            table.getRow(1).getCell(0).setText("A-1");
            table.getRow(1).getCell(1).setText("ready");
            document.write(output);
            return output.toByteArray();
        }
    }

    private static byte[] zip(java.util.Map<String, String> entries) throws IOException {
        try (ByteArrayOutputStream output = new ByteArrayOutputStream();
             ZipOutputStream zip = new ZipOutputStream(output)) {
            for (var entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
            zip.finish();
            return output.toByteArray();
        }
    }
}
