package com.rembyte.model;

import com.rembyte.model.Money;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Чистая логика заказа: пересчёт суммы, работа с составом, статус оплаты,
 * хранение списков вложений строкой.
 */
class OrderTest {

    private static OrderLine line(String name, double price, int qty) {
        OrderLine l = new OrderLine();
        l.setName(name);
        l.setUnitPrice(Money.of(price));
        l.setQuantity(qty);
        return l;
    }

    @Test
    void recalcTotalSumsPriceTimesQuantityAcrossLines() {
        Order order = new Order();
        order.setLines(List.of(line("A", 100.0, 2), line("B", 50.0, 3)));

        assertThat(order.getTotalPrice()).isEqualByComparingTo(Money.of(350.0));
    }

    @Test
    void setLinesAssignsBackReferenceAndSequentialSortOrder() {
        Order order = new Order();
        order.setLines(List.of(line("A", 10, 1), line("B", 20, 1), line("C", 30, 1)));

        assertThat(order.getLines()).extracting(OrderLine::getOrder).containsOnly(order);
        assertThat(order.getLines()).extracting(OrderLine::getSortOrder).containsExactly(0, 1, 2);
    }

    @Test
    void setLinesNullClearsCompositionAndZeroesTotal() {
        Order order = new Order();
        order.setLines(List.of(line("A", 10, 1)));
        order.setLines(null);

        assertThat(order.getLines()).isEmpty();
        assertThat(order.getTotalPrice()).isEqualByComparingTo(Money.of(0.0));
    }

    @Test
    void addLineAppendsWithNextSortOrderAndRecalculates() {
        Order order = new Order();
        order.setLines(List.of(line("A", 100, 1)));
        order.addLine(line("B", 25, 4));

        assertThat(order.getLines()).hasSize(2);
        assertThat(order.getLines().get(1).getSortOrder()).isEqualTo(1);
        assertThat(order.getTotalPrice()).isEqualByComparingTo(Money.of(200.0));
    }

    @Test
    void removeLineByIdRecalculatesAndReportsWhetherItHit() {
        Order order = new Order();
        OrderLine a = line("A", 100, 1);
        a.setId(1L);
        OrderLine b = line("B", 40, 1);
        b.setId(2L);
        order.setLines(List.of(a, b));

        assertThat(order.removeLine(2L)).isTrue();
        assertThat(order.getTotalPrice()).isEqualByComparingTo(Money.of(100.0));
        assertThat(order.removeLine(999L)).isFalse();
    }

    @Test
    void paymentStatusReflectsPaidVsTotal() {
        Order order = new Order();
        order.setLines(List.of(line("A", 1000, 1)));

        order.setPaidAmount(Money.of(0.0));
        assertThat(order.getPaymentStatus()).isEqualTo("Не оплачено");

        order.setPaidAmount(Money.of(400.0));
        assertThat(order.getPaymentStatus()).isEqualTo("Частично оплачено");
        assertThat(order.getBalance()).isEqualByComparingTo(Money.of(600.0));

        order.setPaidAmount(Money.of(1000.0));
        assertThat(order.getPaymentStatus()).isEqualTo("Оплачено");
        assertThat(order.getBalance()).isEqualByComparingTo(Money.of(0.0));
    }

    @Test
    void balanceNeverGoesNegativeOnOverpayment() {
        Order order = new Order();
        order.setLines(List.of(line("A", 100, 1)));
        order.setPaidAmount(Money.of(250.0));

        assertThat(order.getBalance()).isEqualByComparingTo(Money.of(0.0));
        assertThat(order.getPaymentStatus()).isEqualTo("Оплачено");
    }

    @Test
    void attachmentUrlsRoundTripThroughStringStorage() {
        Order order = new Order();
        order.addPhotoUrls(List.of("/a.jpg", "/b.jpg"));
        order.addPhotoUrls(List.of("/c.jpg"));
        order.addVideoUrls(List.of("/v.mp4"));

        assertThat(order.getPhotoUrls()).containsExactly("/a.jpg", "/b.jpg", "/c.jpg");
        assertThat(order.getVideoUrls()).containsExactly("/v.mp4");
        assertThat(order.getFileUrls()).isEmpty();
    }

    @Test
    void removeAttachmentUrlFindsItAcrossPhotoVideoFileLists() {
        Order order = new Order();
        order.addPhotoUrls(List.of("/p.jpg"));
        order.addVideoUrls(List.of("/v.mp4"));
        order.addFileUrls(List.of("/doc.pdf"));

        assertThat(order.removeAttachmentUrl("/v.mp4")).isTrue();
        assertThat(order.getVideoUrls()).isEmpty();
        assertThat(order.removeAttachmentUrl("/missing")).isFalse();
        assertThat(order.getPhotoUrls()).containsExactly("/p.jpg");
        assertThat(order.getFileUrls()).containsExactly("/doc.pdf");
    }

    /** Регресс double: 0.1 + 0.2 давало 0.30000000000000004 в суммах. */
    @Test
    void moneyIsExactToTheKopeck() {
        Order order = new Order();
        order.setLines(List.of(line("A", 0.1, 1), line("B", 0.2, 1)));

        assertThat(order.getTotalPrice()).isEqualTo(new java.math.BigDecimal("0.30"));
    }

    @Test
    void overdueOnlyWhenDuePassedAndStillInWork() {
        Order order = new Order();
        order.setStatus("IN_PROGRESS");
        order.setDueDate(java.time.LocalDate.now().minusDays(1));
        assertThat(order.isOverdue()).isTrue();

        order.setStatus("READY");
        assertThat(order.isOverdue()).as("готов — уже не просрочен").isFalse();

        order.setStatus("NEW");
        order.setDueDate(java.time.LocalDate.now());
        assertThat(order.isOverdue()).as("сегодня — ещё в срок").isFalse();

        order.setDueDate(null);
        assertThat(order.isOverdue()).isFalse();
    }

    @Test
    void warrantyRunsFromCompletionDate() {
        Order order = new Order();
        order.setWarrantyDays(30);
        assertThat(order.getWarrantyUntil()).as("не завершён — гарантия ещё не началась").isNull();

        order.setCompletedAt(java.time.LocalDateTime.now().minusDays(10));
        assertThat(order.getWarrantyUntil()).isEqualTo(java.time.LocalDate.now().plusDays(20));
        assertThat(order.isWarrantyActive()).isTrue();

        order.setCompletedAt(java.time.LocalDateTime.now().minusDays(31));
        assertThat(order.isWarrantyActive()).isFalse();

        order.setWarrantyDays(0);
        assertThat(order.getWarrantyDays()).as("0 = без гарантии").isNull();
    }

    @Test
    void netProfitSubtractsMaterialsAndStockPartsCost() {
        PartItem ssd = new PartItem();
        ssd.setTitle("SSD");
        ssd.setPurchasePrice(Money.of(1500));

        OrderLine work = line("Установка", 1000, 1);
        OrderLine part = line("SSD", 2500, 1);
        part.setPartItem(ssd);

        Order order = new Order();
        order.setLines(List.of(work, part));
        order.setMaterialCost(Money.of(100));

        assertThat(order.getTotalPrice()).isEqualByComparingTo("3500");
        assertThat(order.getPartsCost()).isEqualByComparingTo("1500");
        assertThat(order.getNetProfit()).isEqualByComparingTo("1900"); // 3500 − 100 − 1500
    }

    @Test
    void negativeMaterialCostIsClampedToZero() {
        Order order = new Order();
        order.setMaterialCost(Money.of(-50));
        assertThat(order.getMaterialCost()).isEqualByComparingTo("0");
    }
}
