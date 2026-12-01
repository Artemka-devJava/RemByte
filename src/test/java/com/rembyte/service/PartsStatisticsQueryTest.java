package com.rembyte.service;

import com.rembyte.model.Money;
import com.rembyte.model.PartItem;
import com.rembyte.model.PartLot;
import com.rembyte.model.PartsBudget;
import com.rembyte.repository.PartItemPhotoRepository;
import com.rembyte.repository.PartItemRepository;
import com.rembyte.repository.PartLotRepository;
import com.rembyte.repository.PartsBudgetRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Статистика «Комплектующих» считается агрегатными JPQL-запросами — проверяем
 * их на настоящей БД (H2), а не на моках.
 */
@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class PartsStatisticsQueryTest {

    @Autowired TestEntityManager em;
    @Autowired PartItemRepository itemRepository;
    @Autowired PartLotRepository lotRepository;
    @Autowired PartItemPhotoRepository photoRepository;
    @Autowired PartsBudgetRepository budgetRepository;

    PartsService service;

    @BeforeEach
    void setUp() {
        service = new PartsService(itemRepository, lotRepository, photoRepository, budgetRepository);
    }

    private PartItem item(String title, String purchase, String status, LocalDateTime purchaseDate) {
        PartItem it = new PartItem();
        it.setTitle(title);
        it.setPurchasePrice(Money.of(purchase));
        it.setPurchaseDate(purchaseDate);
        it.setStatus(status);
        return em.persistAndFlush(it);
    }

    @Test
    void balanceInventoryAndPeriodFiguresComeFromAggregates() {
        PartsBudget budget = new PartsBudget();
        budget.setStartingAmount(Money.of("10000"));
        em.persistAndFlush(budget);

        LocalDateTime now = LocalDateTime.now();
        LocalDateTime longAgo = now.minusYears(1);

        item("В наличии", "2000", "IN_STOCK", now);

        PartItem sold = item("Продана", "1000", "SOLD", longAgo);
        sold.setSalePrice(Money.of("1800"));
        sold.setSaleDate(now);
        em.persistAndFlush(sold);

        PartItem used = item("В заказе", "700", "USED", now);
        used.setSalePrice(Money.of("700"));
        used.setSaleDate(now);
        used.setUsedOrderId(1L);
        em.persistAndFlush(used);

        PartLot lot = new PartLot("Лот");
        lot.setStatus("SOLD");
        lot.setSalePrice(Money.of("5000"));
        lot.setSaleDate(now);
        lot = em.persistAndFlush(lot);
        for (String p : new String[]{"1500", "1200"}) {
            PartItem inLot = item("Деталь лота", p, "SOLD", longAgo);
            inLot.setLot(lot);
            inLot.setSaleDate(now);
            em.persistAndFlush(inLot);
        }
        em.clear();

        PartsStatistics all = service.getStatistics(null, null);
        // 10000 − (2000 + 1000 + 700 + 1500 + 1200) + 1800 (поштучно) + 5000 (лот) + 700 (в заказ по себестоимости)
        assertThat(all.getCurrentBalance()).isEqualByComparingTo("11100");
        assertThat(all.getInventoryValue()).isEqualByComparingTo("2000");
        assertThat(all.getSoldCount()).isEqualTo(2);              // деталь + лот
        assertThat(all.getRevenueSum()).isEqualByComparingTo("6800");
        assertThat(all.getProfitSum()).isEqualByComparingTo("3100"); // 800 + (5000 − 2700)
        assertThat(all.getUsedCount()).isEqualTo(1);
        assertThat(all.getUsedSum()).isEqualByComparingTo("700");

        PartsStatistics lastMonth = service.getStatistics(now.minusMonths(1), null);
        assertThat(lastMonth.getPurchasedCount()).as("закупки годичной давности не входят").isEqualTo(2);
        assertThat(lastMonth.getPurchasedSum()).isEqualByComparingTo("2700");
    }

    @Test
    void emptyStoreGivesZerosNotNulls() {
        PartsStatistics s = service.getStatistics(null, null);
        assertThat(s.getCurrentBalance()).isEqualByComparingTo("0");
        assertThat(s.getInventoryValue()).isEqualByComparingTo("0");
        assertThat(s.getRevenueSum()).isEqualByComparingTo("0");
        assertThat(s.getSoldCount()).isZero();
    }
}
