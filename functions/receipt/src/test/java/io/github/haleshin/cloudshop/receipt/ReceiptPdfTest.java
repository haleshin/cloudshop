package io.github.haleshin.cloudshop.receipt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

class ReceiptPdfTest {

    private static final String ID = "3f2b8c1e-9a4d-4e7f-8b6a-0c1d2e3f4a5b";

    static Order order(String customer, Order.Item... items) {
        return new Order(ID, "user-1", customer, "2026-12-13T09:05:00.000Z", "USD", List.of(items),
                new BigDecimal("31.47"));
    }

    static Order.Item item(String title, String price, int quantity, String lineTotal) {
        return new Order.Item(1, title, new BigDecimal(price), quantity, new BigDecimal(lineTotal));
    }

    @Test
    void aReceiptHasEverything() throws IOException {
        byte[] pdf = ReceiptPdf.render(order("Ada Lovelace",
                item("Essence Mascara Lash Princess", "9.99", 2, "19.98"),
                item("Eyeshadow Palette with Mirror", "11.49", 1, "11.49")));

        assertEquals("%PDF", new String(pdf, 0, 4, StandardCharsets.US_ASCII));
        String text = text(pdf);
        assertTrue(text.contains("Cloudshop receipt"), text);
        assertTrue(text.contains("Order ID: " + ID), text);
        assertTrue(text.contains("Date: 2026-12-13 09:05 UTC"), text);
        assertTrue(text.contains("Customer: Ada Lovelace"), text);
        assertTrue(text.contains("Essence Mascara Lash Princess 2 9.99 19.98"), text);
        assertTrue(text.contains("Eyeshadow Palette with Mirror 1 11.49 11.49"), text);
        assertTrue(text.contains("Total: 31.47 USD"), text);
    }

    @Test
    void aTurkishNameRendersWithoutItsMissingLetters() throws IOException {
        // ş ğ ı İ aren't in WinAnsi and lose their marks; ü is, and stays.
        byte[] pdf = ReceiptPdf.render(order("Şükrü Ağaoğlu Işıl İnce", item("Çay", "1.00", 1, "1.00")));
        String text = text(pdf);
        assertTrue(text.contains("Customer: Sükrü Agaoglu Isil Ince"), text);
        assertTrue(text.contains("Çay"), text);
    }

    @Test
    void anyOtherUnknownCharacterBecomesAQuestionMark() throws IOException {
        // € is in WinAnsi; Chinese, an emoji (two UTF-16 chars, one code point) and Greek aren't.
        byte[] pdf = ReceiptPdf.render(order("Zoë", item("Mug 茶 €5 😀 λ", "5.00", 1, "5.00")));
        String text = text(pdf);
        assertTrue(text.contains("Mug ? €5 ? ?"), text);
        assertTrue(text.contains("Customer: Zoë"), text);
    }

    @Test
    void winAnsiCases() {
        PDType1Font helvetica = new PDType1Font(FontName.HELVETICA);
        assertEquals("sSgGiI", ReceiptPdf.winAnsi("şŞğĞıİ", helvetica));
        assertEquals("çöüÇÖÜ", ReceiptPdf.winAnsi("çöüÇÖÜ", helvetica));
        assertEquals("a b", ReceiptPdf.winAnsi("a\nb", helvetica));
        assertEquals("?", ReceiptPdf.winAnsi("😀", helvetica));
        assertEquals("", ReceiptPdf.winAnsi(null, helvetica));
    }

    @Test
    void aLongTitleIsCutAndManyLinesGoOnMorePages() throws IOException {
        List<Order.Item> items = new ArrayList<>();
        for (int i = 1; i <= 60; i++) {
            items.add(item("Item " + i + " " + "very long title ".repeat(8), "1.00", 1, "1.00"));
        }
        Order big = new Order(ID, "user-1", "Ada", "2026-12-13T09:05:00.000Z", "USD", items, new BigDecimal("60.00"));
        byte[] pdf = ReceiptPdf.render(big);
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            assertTrue(doc.getNumberOfPages() > 1);
        }
        String text = text(pdf);
        assertTrue(text.contains("Item 60 very long title"), text);
        assertTrue(text.contains("..."), text);
        assertTrue(text.contains("Total: 60.00 USD"), text);
    }

    @Test
    void missingOptionalTextStillRenders() throws IOException {
        Order bare = new Order(ID, "user-1", "", "not a date", null, null, new BigDecimal("0"));
        String text = text(ReceiptPdf.render(bare));
        assertTrue(text.contains("Customer: -"), text);
        assertTrue(text.contains("Date: not a date"), text);
        assertTrue(text.contains("Total: 0.00 USD"), text);
    }

    static String text(byte[] pdf) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(doc);
        }
    }
}
