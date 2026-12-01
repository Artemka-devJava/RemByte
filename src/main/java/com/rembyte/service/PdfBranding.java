package com.rembyte.service;

import com.lowagie.text.Chunk;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.Image;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.pdf.BaseFont;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.rembyte.model.CompanySettings;
import com.rembyte.model.Money;
import com.rembyte.model.Order;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;

import java.awt.Color;
import java.io.InputStream;
import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;

/**
 * Общее оформление PDF-документов по заказу (акт приёмки, гарантийный талон):
 * шрифт с кириллицей, логотип, шапка с реквизитами компании, строки «поле: значение».
 * Шрифт и логотип грузятся один раз на всё приложение.
 */
final class PdfBranding {

    private static final Logger log = LoggerFactory.getLogger(PdfBranding.class);

    private static volatile BaseFont baseFont;
    private static volatile byte[] logoBytes;
    private static volatile boolean logoLoaded;

    private PdfBranding() {}

    /** Шапка: логотип слева + название/подзаголовок/адрес/телефон/email. */
    static PdfPTable header(CompanySettings c) throws Exception {
        BaseFont bf = font();
        Font nameFont = new Font(bf, 13, Font.BOLD);
        Font small = new Font(bf, 9, Font.NORMAL, new Color(90, 90, 90));

        boolean hasLogo = logo() != null;
        PdfPTable t = new PdfPTable(hasLogo ? new float[]{1f, 4f} : new float[]{1f});
        t.setWidthPercentage(100);
        t.getDefaultCell().setBorder(PdfPCell.NO_BORDER);
        t.getDefaultCell().setPaddingBottom(2f);

        if (hasLogo) {
            Image img = Image.getInstance(logo());
            img.scaleToFit(96f, 56f);
            PdfPCell logoCell = new PdfPCell(img, false);
            logoCell.setBorder(PdfPCell.NO_BORDER);
            logoCell.setVerticalAlignment(Element.ALIGN_TOP);
            logoCell.setPaddingRight(10f);
            t.addCell(logoCell);
        }

        Paragraph info = new Paragraph();
        info.setLeading(13f);
        info.add(new Chunk(orDefault(c.getName(), "FixByte"), nameFont));
        info.add(Chunk.NEWLINE);
        info.add(new Chunk(orDefault(c.getSubtitle(), "Сервисный центр · ремонт техники"), small));
        for (String line : new String[]{c.getAddress(), contact(c)}) {
            if (line != null && !line.isBlank()) {
                info.add(Chunk.NEWLINE);
                info.add(new Chunk(line, small));
            }
        }
        PdfPCell infoCell = new PdfPCell(info);
        infoCell.setBorder(PdfPCell.NO_BORDER);
        infoCell.setVerticalAlignment(Element.ALIGN_MIDDLE);
        t.addCell(infoCell);
        return t;
    }

    /** Строка «Жирная подпись: значение». */
    static Paragraph field(String labelText, String valueText) {
        BaseFont bf = font();
        Paragraph p = new Paragraph();
        p.setSpacingAfter(10f);
        p.add(new Chunk(labelText + " ", new Font(bf, 11, Font.BOLD)));
        p.add(new Phrase(valueText, new Font(bf, 11, Font.NORMAL)));
        return p;
    }

    static String clientLine(Order order) {
        if (order.getClient() == null) return "—";
        String name = safe(order.getClient().getName());
        String phone = safe(order.getClient().getPhone());
        return phone.isEmpty() ? name : name + ", тел. " + phone;
    }

    /** «3 500 руб.» / «1 234,50 руб.» */
    static String rub(BigDecimal v) {
        DecimalFormatSymbols sym = new DecimalFormatSymbols(Locale.forLanguageTag("ru"));
        sym.setGroupingSeparator(' ');
        return new DecimalFormat("#,##0.##", sym).format(Money.nz(v)) + " руб.";
    }

    static String blankIfEmpty(String s) {
        return (s == null || s.isBlank()) ? "—" : s.trim();
    }

    static String orDefault(String v, String fallback) {
        return (v == null || v.isBlank()) ? fallback : v.trim();
    }

    static String safe(String s) {
        return s == null ? "" : s.trim();
    }

    private static String contact(CompanySettings c) {
        String phone = c.getPhone() == null ? "" : c.getPhone().trim();
        String email = c.getEmail() == null ? "" : c.getEmail().trim();
        if (phone.isEmpty() && email.isEmpty()) return null;
        if (phone.isEmpty()) return email;
        if (email.isEmpty()) return "тел. " + phone;
        return "тел. " + phone + "   " + email;
    }

    static byte[] logo() {
        if (!logoLoaded) {
            synchronized (PdfBranding.class) {
                if (!logoLoaded) {
                    try (InputStream in = new ClassPathResource("static/images/logo.png").getInputStream()) {
                        logoBytes = in.readAllBytes();
                    } catch (Exception e) {
                        log.warn("Логотип для PDF не загружен (static/images/logo.png): {}", e.getMessage());
                        logoBytes = null;
                    }
                    logoLoaded = true;
                }
            }
        }
        return logoBytes;
    }

    static BaseFont font() {
        BaseFont f = baseFont;
        if (f == null) {
            synchronized (PdfBranding.class) {
                if (baseFont == null) {
                    try (InputStream in = new ClassPathResource("fonts/DroidSans.ttf").getInputStream()) {
                        byte[] bytes = in.readAllBytes();
                        baseFont = BaseFont.createFont("DroidSans.ttf", BaseFont.IDENTITY_H,
                                BaseFont.EMBEDDED, true, bytes, null);
                    } catch (Exception e) {
                        throw new IllegalStateException("Не удалось загрузить шрифт PDF (fonts/DroidSans.ttf)", e);
                    }
                }
                f = baseFont;
            }
        }
        return f;
    }
}
