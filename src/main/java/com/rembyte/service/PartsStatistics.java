package com.rembyte.service;

import com.rembyte.model.Money;

import java.math.BigDecimal;

public class PartsStatistics {
    private long purchasedCount;
    private BigDecimal purchasedSum = Money.ZERO;
    private long soldCount;
    private BigDecimal revenueSum = Money.ZERO;
    private BigDecimal profitSum = Money.ZERO;
    private BigDecimal currentBalance = Money.ZERO;
    private BigDecimal inventoryValue = Money.ZERO;
    /** Деталей передано в ремонт по заказам за период (по себестоимости). */
    private long usedCount;
    private BigDecimal usedSum = Money.ZERO;

    public PartsStatistics() {}

    public long getPurchasedCount() { return purchasedCount; }
    public void setPurchasedCount(long purchasedCount) { this.purchasedCount = purchasedCount; }

    public BigDecimal getPurchasedSum() { return purchasedSum; }
    public void setPurchasedSum(BigDecimal purchasedSum) { this.purchasedSum = Money.nz(purchasedSum); }

    public long getSoldCount() { return soldCount; }
    public void setSoldCount(long soldCount) { this.soldCount = soldCount; }

    public BigDecimal getRevenueSum() { return revenueSum; }
    public void setRevenueSum(BigDecimal revenueSum) { this.revenueSum = Money.nz(revenueSum); }

    public BigDecimal getProfitSum() { return profitSum; }
    public void setProfitSum(BigDecimal profitSum) { this.profitSum = Money.nz(profitSum); }

    public BigDecimal getCurrentBalance() { return currentBalance; }
    public void setCurrentBalance(BigDecimal currentBalance) { this.currentBalance = Money.nz(currentBalance); }

    public BigDecimal getInventoryValue() { return inventoryValue; }
    public void setInventoryValue(BigDecimal inventoryValue) { this.inventoryValue = Money.nz(inventoryValue); }

    public long getUsedCount() { return usedCount; }
    public void setUsedCount(long usedCount) { this.usedCount = usedCount; }

    public BigDecimal getUsedSum() { return usedSum; }
    public void setUsedSum(BigDecimal usedSum) { this.usedSum = Money.nz(usedSum); }
}
