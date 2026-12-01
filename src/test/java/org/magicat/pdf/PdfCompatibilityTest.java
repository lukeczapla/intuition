package org.magicat.pdf;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.magicat.util.TikaTool;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PdfCompatibilityTest {
    @Test
    void extractAndHighlightTheSamePdf(@TempDir Path directory) throws Exception {
        Path pdf = directory.resolve("article.pdf");
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage();
            document.addPage(page);
            try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
                stream.beginText();
                stream.setFont(PDType1Font.HELVETICA, 12);
                stream.newLineAtOffset(72, 700);
                stream.showText("KRAS alteration in the article");
                stream.endText();
            }
            document.save(pdf.toFile());
        }

        assertTrue(TikaTool.parseDocument(pdf.toString()).contains("KRAS alteration"));
        assertTrue(TikaTool.parseDocumentHTML(pdf.toString()).contains("KRAS alteration"));
        byte[] highlighted = new PDFHighlighter().highlight(Files.readAllBytes(pdf), List.of("KRAS"));
        try (PDDocument result = PDDocument.load(highlighted)) {
            assertTrue(result.getPage(0).getAnnotations().stream()
                    .anyMatch(annotation -> "Highlight".equals(annotation.getSubtype())));
        }
    }
}
