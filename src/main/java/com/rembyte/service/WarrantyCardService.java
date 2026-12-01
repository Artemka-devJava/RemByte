package com.rembyte.service;

import com.lowagie.text.Chunk;
import com.lowagie.text.Document;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.pdf.BaseFont;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import com.rembyte.model.CompanySettings;
import com.rembyte.model.Order;
import com.rembyte.model.OrderAttachment;
import com.rembyte.model.OrderLine;
import com.rembyte.repository.OrderAttachmentRepository;
import com.rembyte.repository.OrderRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

/**
 * Гарантийный талон (PDF) по завершённому заказу: перечень работ, срок гарантии
 * и дата её окончания, условия. Сохраняется в заказ как вложение
 * {@link OrderAttachment.AttachmentType#WARRANTY} (одна актуальная копия).
 */
@Service
public class WarrantyCardService {

    public static final String WARRANTY_STORED_NAME = "warranty-card.pdf";

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    static final String CONDITIONS =
            "Гарантия распространяется на выполненные работы и установленные детали, указанные в талоне. "
            + "Гарантия не распространяется на механические повреждения, следы жидкости, повреждения от "
            + "перепадов напряжения, а также на устройства, вскрытые или отремонтированные третьими лицами. "
            + "Гарантийный ремонт выполняется при предъявлении этого талона.";

    private final OrderRepository orderRepository;
    private final OrderAttachmentRepository attachmentRepository;
    private final CompanySettingsService companySettings;

    public WarrantyCardService(OrderRepository orderRepository,
                               OrderAttachmentRepository attachmentRepository,
                               CompanySettingsService companySettings) {
        this.orderRepository = orderRepository;
        this.attachmentRepository = attachmentRepository;
        this.companySettings = companySettings;
    }

    /**
     * Сформировать талон и сохранить его в заказ.
     * @throws IllegalArgumentException заказа нет
     * @throws IllegalStateException гарантия не задана или заказ не завершён
     */
    @Transactional
    public byte[] renderAndStore(Long orderId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new IllegalArgumentException("Заказ не найден: " + orderId));
        if (order.getWarrantyDays() == null) {
            throw new IllegalStateException("У заказа не указан срок гарантии");
        }
        if (order.getCompletedAt() == null) {
            throw new IllegalStateException("Гарантийный талон выдаётся по завершённому заказу");
        }

        byte[] pdf = render(order);

        OrderAttachment att = attachmentRepository
                .findByOrderIdAndStoredName(orderId, WARRANTY_STORED_NAME)
                .orElseGet(OrderAttachment::new);
        att.setOrder(order);
        att.setStoredName(WARRANTY_STORED_NAME);
        att.setOriginalName("Гарантийный талон " + PdfBranding.safe(order.getOrderNumber()) + ".pdf");
        att.setContentType("application/pdf");
        att.setAttachmentType(OrderAttachment.AttachmentType.WARRANTY);
        att.setContent(pdf);
        attachmentRepository.save(att);
        return pdf;
    }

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
            Font bold = new Font(bf, 11, Font.BOLD);
            Font small = new Font(bf, 9, Font.NORMAL, new Color(70, 70, 70));

            doc.add(PdfBranding.header(company));

            Paragraph title = new Paragraph("ГАРАНТИЙНЫЙ ТАЛОН", h1);
            title.setAlignment(Element.ALIGN_CENTER);
            title.setSpacingBefore(16f);
            title.setSpacingAfter(6f);
            doc.add(title);

            LocalDate issued = order.getCompletedAt() != null ? order.getCompletedAt().toLocalDate() : LocalDate.now();
            Paragraph sub = new Paragraph("к заказу № " + PdfBranding.safe(order.getOrderNumber())
                    + "   от " + issued.format(DATE), body);
            sub.setAlignment(Element.ALIGN_CENTER);
            sub.setSpacingAfter(16f);
            doc.add(sub);

            doc.add(PdfBranding.field("Клиент:", PdfBranding.clientLine(order)));
            String device = order.getDevice() != null ? order.getDevice().getLabel()
                    : PdfBranding.blankIfEmpty(order.getDeviceDescription());
            doc.add(PdfBranding.field("Устройство:", device));

            Paragraph worksLabel = new Paragraph("Выполненные работы и установленные детали:", bold);
            worksLabel.setSpacingAfter(6f);
            doc.add(worksLabel);
            doc.add(worksTable(order, body));

            LocalDate until = order.getWarrantyUntil();
            doc.add(PdfBranding.field("Срок гарантии:", order.getWarrantyDays() + " дн."
                    + (until != null ? "   (до " + until.format(DATE) + " включительно)" : "")));

            Paragraph cond = new Paragraph(CONDITIONS, small);
            cond.setSpacingBefore(10f);
            cond.setLeading(12f);
            doc.add(cond);

            Paragraph signs = new Paragraph();
            signs.setSpacingBefore(36f);
            signs.add(new Chunk("Выдал:   ______________________  /  ______________________\n\n", body));
            signs.add(new Chunk("С условиями гарантии ознакомлен (клиент):  ______________________", body));
            doc.add(signs);

            doc.close();
            return out.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException("Не удалось сформировать гарантийный талон: " + e.getMessage(), e);
        }
    }

    private PdfPTable worksTable(Order order, Font body) {
        PdfPTable t = new PdfPTable(new float[]{6f, 1f, 2f});
        t.setWidthPercentage(100);
        t.setSpacingAfter(12f);
        for (String h : new String[]{"Наименование", "Кол-во", "Сумма"}) {
            PdfPCell c = new PdfPCell(new Phrase(h, body));
            c.setBackgroundColor(new Color(235, 238, 242));
            c.setPadding(4f);
            t.addCell(c);
        }
        if (order.getLines().isEmpty()) {
            PdfPCell c = new PdfPCell(new Phrase(PdfBranding.blankIfEmpty(order.getDeviceDescription()), body));
            c.setColspan(3);
            c.setPadding(4f);
            t.addCell(c);
        }
        for (OrderLine l : order.getLines()) {
            t.addCell(cell(l.getName() + (l.getPartItem() != null ? " (деталь)" : ""), body, Element.ALIGN_LEFT));
            t.addCell(cell(String.valueOf(l.getQuantity()), body, Element.ALIGN_CENTER));
            t.addCell(cell(PdfBranding.rub(l.getLineTotal()), body, Element.ALIGN_RIGHT));
        }
        return t;
    }

    private static PdfPCell cell(String text, Font f, int align) {
        PdfPCell c = new PdfPCell(new Phrase(text, f));
        c.setPadding(4f);
        c.setHorizontalAlignment(align);
        return c;
    }
}
