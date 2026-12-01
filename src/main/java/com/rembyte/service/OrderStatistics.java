package com.rembyte.service;

import com.rembyte.model.Money;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Итоги по заказам за период. Считаются агрегатными запросами в БД
 * (см. OrderRepository.periodTotals), а не перебором заказов в памяти.
 */
public class OrderStatistics {
    private long totalOrders;
    private long completedOrders;
    private BigDecimal totalRevenue = Money.ZERO;
    private BigDecimal totalPaid = Money.ZERO;
    private BigDecimal averageOrderPrice = Money.ZERO;
    private BigDecimal totalMaterialCost = Money.ZERO;
    /** Себестоимость деталей со склада, поставленных в заказы периода. */
    private BigDecimal totalPartsCost = Money.ZERO;
    /** Выручка минус расходники минус детали. */
    private BigDecimal netProfit = Money.ZERO;
    /** Разбивка по мастерам (null-мастер — «без мастера»). */
    private List<AssigneeStats> byAssignee = new ArrayList<>();

    public record AssigneeStats(Long assigneeId, String name, long orders, long completed,
                                BigDecimal revenue, BigDecimal paid) {}

    /**
     * Поступления за период по способу оплаты (по дате платежа, а не заказа):
     * сколько реально пришло наличными, картой, переводом, в рассрочку.
     */
    public record MethodStats(String method, String label, long payments, BigDecimal amount) {}

    private List<MethodStats> byPaymentMethod = new ArrayList<>();
    private BigDecimal paymentsReceived = Money.ZERO;

    public List<MethodStats> getByPaymentMethod() { return byPaymentMethod; }
    public void setByPaymentMethod(List<MethodStats> v) { this.byPaymentMethod = v == null ? new ArrayList<>() : v; }
    /** Всего поступило денег за период (сумма платежей по дате платежа). */
    public BigDecimal getPaymentsReceived() { return paymentsReceived; }
    public void setPaymentsReceived(BigDecimal v) { this.paymentsReceived = Money.nz(v); }

    public OrderStatistics() {}

    public long getTotalOrders() { return totalOrders; }
    public void setTotalOrders(long totalOrders) { this.totalOrders = totalOrders; }
    public long getCompletedOrders() { return completedOrders; }
    public void setCompletedOrders(long completedOrders) { this.completedOrders = completedOrders; }
    public BigDecimal getTotalRevenue() { return totalRevenue; }
    public void setTotalRevenue(BigDecimal totalRevenue) { this.totalRevenue = Money.nz(totalRevenue); }
    public BigDecimal getTotalPaid() { return totalPaid; }
    public void setTotalPaid(BigDecimal totalPaid) { this.totalPaid = Money.nz(totalPaid); }
    public BigDecimal getAverageOrderPrice() { return averageOrderPrice; }
    public void setAverageOrderPrice(BigDecimal averageOrderPrice) { this.averageOrderPrice = Money.nz(averageOrderPrice); }
    public BigDecimal getTotalMaterialCost() { return totalMaterialCost; }
    public void setTotalMaterialCost(BigDecimal totalMaterialCost) { this.totalMaterialCost = Money.nz(totalMaterialCost); }
    public BigDecimal getTotalPartsCost() { return totalPartsCost; }
    public void setTotalPartsCost(BigDecimal totalPartsCost) { this.totalPartsCost = Money.nz(totalPartsCost); }
    public BigDecimal getNetProfit() { return netProfit; }
    public void setNetProfit(BigDecimal netProfit) { this.netProfit = Money.nz(netProfit); }
    public List<AssigneeStats> getByAssignee() { return byAssignee; }
    public void setByAssignee(List<AssigneeStats> byAssignee) { this.byAssignee = byAssignee == null ? new ArrayList<>() : byAssignee; }
}
