package io.github.haleshin.cloudshop.receipt;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Map;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName;

/**
 * Draws the receipt: a title, the order ID, the date, the customer, one row per item and the total.
 *
 * <p>Helvetica is one of the PDF "standard 14" fonts every reader has, so no font file is embedded or
 * shipped. It only knows the WinAnsi (Windows-1252) characters, and PDFBox throws on anything else,
 * so every text goes through {@link #winAnsi} first (F7): Turkish letters lose their marks, and any
 * other unknown character becomes {@code ?}. A strange product title can never crash a receipt.
 *
 * <p>PDFBox looks for system fonts when it builds a font, and caches what it found in
 * {@code ~/.pdfbox.cache}. On Lambda the home directory is read-only; PDFBox then falls back to
 * {@code java.io.tmpdir} (/tmp) by itself, so nothing needs configuring.
 */
final class ReceiptPdf {

    private static final float MARGIN = 50;
    private static final float RIGHT = PDRectangle.A4.getWidth() - MARGIN;
    private static final float BOTTOM = 70;
    private static final float ROW = 16;

    // Columns: the title is left-aligned; the numbers are right-aligned at these x positions.
    private static final float TITLE_WIDTH = 280;
    private static final float QTY_RIGHT = 370;
    private static final float PRICE_RIGHT = 440;
    private static final float LINE_TOTAL_RIGHT = RIGHT;

    private static final DateTimeFormatter DATE =
            DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC);

    /** Turkish letters that WinAnsi lacks, mapped to their plain Latin base letter. */
    private static final Map<Integer, String> TURKISH = Map.of(
            (int) 'ş', "s", (int) 'Ş', "S",
            (int) 'ğ', "g", (int) 'Ğ', "G",
            (int) 'ı', "i", (int) 'İ', "I");

    private ReceiptPdf() {
    }

    static byte[] render(Order order) {
        try (PDDocument doc = new PDDocument()) {
            PDFont regular = new PDType1Font(FontName.HELVETICA);
            PDFont bold = new PDType1Font(FontName.HELVETICA_BOLD);
            String currency = order.currency() == null || order.currency().isBlank() ? "USD" : order.currency();

            Page page = new Page(doc);
            float y = PDRectangle.A4.getHeight() - MARGIN - 10;

            page.left(bold, 20, MARGIN, y, "Cloudshop receipt");
            y -= 34;
            page.left(regular, 11, MARGIN, y, "Order ID: " + order.orderId());
            y -= ROW;
            page.left(regular, 11, MARGIN, y, "Date: " + date(order.createdAt()));
            y -= ROW;
            String customer = order.customerName() == null || order.customerName().isBlank()
                    ? "-" : order.customerName();
            page.left(regular, 11, MARGIN, y, "Customer: " + customer);
            y -= 30;

            y = page.header(bold, y, currency);
            for (Order.Item item : order.items()) {
                if (y < BOTTOM) {
                    page.close();
                    page = new Page(doc);
                    y = page.header(bold, PDRectangle.A4.getHeight() - MARGIN, currency);
                }
                page.left(regular, 10, MARGIN, y, fit(winAnsi(item.title(), regular), regular, 10, TITLE_WIDTH));
                page.right(regular, 10, QTY_RIGHT, y, Integer.toString(item.quantity()));
                page.right(regular, 10, PRICE_RIGHT, y, money(item.price()));
                page.right(regular, 10, LINE_TOTAL_RIGHT, y, money(item.lineTotal()));
                y -= ROW;
            }

            if (y < BOTTOM) {
                page.close();
                page = new Page(doc);
                y = PDRectangle.A4.getHeight() - MARGIN;
            }
            page.rule(y + ROW - 4);
            y -= 6;
            page.right(bold, 12, LINE_TOTAL_RIGHT, y, "Total: " + money(order.total()) + " " + currency);
            page.close();

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException("could not render the receipt", e);
        }
    }

    /**
     * Makes text safe for the font: Turkish ş ğ ı İ (and capitals) lose their marks, control
     * characters become spaces, and any other character the font can't encode becomes {@code ?}.
     */
    static String winAnsi(String text, PDFont font) {
        if (text == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(text.length());
        text.codePoints().forEach(cp -> {
            String mapped = TURKISH.get(cp);
            if (mapped != null) {
                out.append(mapped);
            } else if (Character.isISOControl(cp)) {
                out.append(' ');
            } else {
                String s = Character.toString(cp);
                out.append(canEncode(font, s) ? s : "?");
            }
        });
        return out.toString();
    }

    private static boolean canEncode(PDFont font, String s) {
        try {
            font.encode(s);
            return true;
        } catch (IllegalArgumentException | IOException e) {
            return false;
        }
    }

    /** Cuts text to the width, ending with "...", so a long title never runs into the next column. */
    private static String fit(String text, PDFont font, float size, float maxWidth) throws IOException {
        if (width(font, size, text) <= maxWidth) {
            return text;
        }
        String cut = text;
        while (!cut.isEmpty() && width(font, size, cut + "...") > maxWidth) {
            cut = cut.substring(0, cut.length() - 1);
        }
        return cut.stripTrailing() + "...";
    }

    private static float width(PDFont font, float size, String text) throws IOException {
        return font.getStringWidth(text) / 1000 * size;
    }

    private static String money(BigDecimal amount) {
        return amount == null ? "-" : amount.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static String date(String createdAt) {
        try {
            return DATE.format(Instant.parse(createdAt));
        } catch (DateTimeParseException | NullPointerException e) {
            return createdAt == null ? "-" : createdAt;
        }
    }

    /** One page and its open content stream. Every text drawn goes through {@link #winAnsi}. */
    private static final class Page {
        private final PDPageContentStream content;

        Page(PDDocument doc) throws IOException {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            content = new PDPageContentStream(doc, page);
        }

        /** The column headers and a line under them; returns the y of the first row. */
        float header(PDFont bold, float y, String currency) throws IOException {
            left(bold, 10, MARGIN, y, "Item");
            right(bold, 10, QTY_RIGHT, y, "Qty");
            right(bold, 10, PRICE_RIGHT, y, "Unit price");
            right(bold, 10, LINE_TOTAL_RIGHT, y, "Line total (" + currency + ")");
            rule(y - 5);
            return y - ROW - 4;
        }

        void left(PDFont font, float size, float x, float y, String text) throws IOException {
            String safe = winAnsi(text, font);
            content.beginText();
            content.setFont(font, size);
            content.newLineAtOffset(x, y);
            content.showText(safe);
            content.endText();
        }

        void right(PDFont font, float size, float rightX, float y, String text) throws IOException {
            String safe = winAnsi(text, font);
            left(font, size, rightX - width(font, size, safe), y, safe);
        }

        void rule(float y) throws IOException {
            content.setLineWidth(0.5f);
            content.moveTo(MARGIN, y);
            content.lineTo(RIGHT, y);
            content.stroke();
        }

        void close() throws IOException {
            content.close();
        }
    }
}
