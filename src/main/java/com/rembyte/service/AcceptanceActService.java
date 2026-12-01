package com.rembyte.service;

import com.lowagie.text.Chunk;
import com.lowagie.text.Document;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.pdf.BaseFont;
import com.lowagie.text.pdf.PdfWriter;
import com.rembyte.model.CompanySettings;
import com.rembyte.model.Money;
import com.rembyte.model.Order;
import com.rembyte.model.OrderAttachment;
import com.rembyte.repository.OrderAttachmentRepository;
import com.rembyte.repository.OrderRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * Генерация «Акта приёма оборудования в ремонт» (PDF) по заказу.
 * <p>
 * Шапка (логотип + реквизиты компании) берётся из тех же настроек, что и
 * чек/квитанция ({@link CompanySettingsService}), оформление — общее с
 * гарантийным талоном ({@link PdfBranding}). Готовый PDF складывается в заказ
 * как вложение {@link OrderAttachment.AttachmentType#ACT} (одна актуальная
 * копия на заказ).
 */
@Service
public class AcceptanceActService {

    /** Фиксированное имя файла акта в заказе — новая генерация заменяет старую копию. */
    public static final String ACT_STORED_NAME = "acceptance-act.pdf";

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm");

    private final OrderRepository orderRepository;
    private final OrderAttachmentRepository attachmentRepository;
    private final CompanySettingsService companySettings;

    public AcceptanceActService(OrderRepository orderRepository,
                                OrderAttachmentRepository attachmentRepository,
                                CompanySettingsService companySettings) {
        this.orderRepository = orderRepository;
        this.attachmentRepository = attachmentRepository;
        this.companySettings = companySettings;
    }

    /**
     * Отрендерить акт по заказу и сохранить его в заказ (заменив предыдущую копию).
     * @return байты PDF
     */
    @Transactional
    public byte[] renderAndStore(Long orderId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new IllegalArgumentException("Заказ не найден: " + orderId));

        byte[] pdf = render(order);

        OrderAttachment att = attachmentRepository
                .findByOrderIdAndStoredName(orderId, ACT_STORED_NAME)
                .orElseGet(OrderAttachment::new);
        att.setOrder(order);
        att.setStoredName(ACT_STORED_NAME);
        att.setOriginalName("Акт приёмки " + PdfBranding.safe(order.getOrderNumber()) + ".pdf");
        att.setContentType("application/pdf");
        att.setAttachmentType(OrderAttachment.AttachmentType.ACT);
        att.setContent(pdf);
        attachmentRepository.save(att);

        return pdf;
    }

    /** Чистый рендер PDF без сохранения — вынесен для тестов. */
    public byte[] render(Order order) {
        CompanySettings company = companySettings.current();

        Document doc = new Document(PageSize.A4, 56, 56, 48, 54);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            PdfWriter.getInstance(doc, out);
            doc.open();

            BaseFont bf = PdfBranding.font();
            Font h1 = new Font(bf, 15, Font.BOLD);
            Font body = new Font(bf, 11, Font.NORMAL);
            Font foot = new Font(bf, 8, Font.NORMAL, Color.GRAY);

            doc.add(PdfBranding.header(company));

            Paragraph title = new Paragraph("АКТ ПРИЁМА ОБОРУДОВАНИЯ В РЕМОНТ", h1);
            title.setAlignment(Element.ALIGN_CENTER);
            title.setSpacingBefore(16f);
            title.setSpacingAfter(6f);
            doc.add(title);

            String number = PdfBranding.safe(order.getOrderNumber());
            String date = order.getCreatedAt() != null ? order.getCreatedAt().format(DATE) : "";
            Paragraph sub = new Paragraph("№ " + number + "   от " + date, body);
            sub.setAlignment(Element.ALIGN_CENTER);
            sub.setSpacingAfter(16f);
            doc.add(sub);

            doc.add(PdfBranding.field("Принято от:", PdfBranding.clientLine(order)));
            if (order.getDevice() != null) {
                doc.add(PdfBranding.field("Устройство:", order.getDevice().getLabel()));
            }
            doc.add(PdfBranding.field("Принято в ремонт:", PdfBranding.blankIfEmpty(order.getDeviceDescription())));
            doc.add(PdfBranding.field("Примерная стоимость ремонта:", price(order)));
            doc.add(PdfBranding.field("Срок ремонта:",
                    order.getDueDate() != null ? "до " + order.getDueDate().format(DATE) : "по договорённости"));

            Paragraph signs = new Paragraph();
            signs.setSpacingBefore(40f);
            signs.add(new Chunk("Сдал (клиент):  ______________________  /  ______________________\n\n", body));
            signs.add(new Chunk("Принял:            ______________________  /  ______________________", body));
            doc.add(signs);

            Paragraph gen = new Paragraph(
                    "Акт сформирован " + LocalDateTime.now().format(DATE_TIME)
                            + ". Оборудование выдаётся при предъявлении этого акта.", foot);
            gen.setSpacingBefore(28f);
            doc.add(gen);

            doc.close();
            return out.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException("Не удалось сформировать PDF акта: " + e.getMessage(), e);
        }
    }

    private static String price(Order order) {
        if (!Money.isPositive(order.getTotalPrice())) return "уточняется";
        return PdfBranding.rub(order.getTotalPrice());
    }
}
