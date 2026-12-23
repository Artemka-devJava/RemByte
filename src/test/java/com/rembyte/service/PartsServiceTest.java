package com.rembyte.service;

import com.rembyte.model.Money;
import com.rembyte.model.PartItem;
import com.rembyte.model.PartItemPhoto;
import com.rembyte.model.PartLot;
import com.rembyte.model.PartsBudget;
import com.rembyte.repository.PartItemPhotoRepository;
import com.rembyte.repository.PartItemRepository;
import com.rembyte.repository.PartLotRepository;
import com.rembyte.repository.PartsBudgetRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PartsServiceTest {

    @Mock PartItemRepository itemRepository;
    @Mock PartLotRepository lotRepository;
    @Mock PartItemPhotoRepository photoRepository;
    @Mock PartsBudgetRepository budgetRepository;

    PartsService service;

    @BeforeEach
    void setUp() {
        service = new PartsService(itemRepository, lotRepository, photoRepository, budgetRepository);
        lenient().when(itemRepository.save(any(PartItem.class))).thenAnswer(i -> i.getArgument(0));
        lenient().when(lotRepository.save(any(PartLot.class))).thenAnswer(i -> i.getArgument(0));
    }

    private PartItem item(long id, String status) {
        PartItem it = new PartItem();
        it.setId(id);
        it.setTitle("Деталь " + id);
        it.setStatus(status);
        lenient().when(itemRepository.findById(id)).thenReturn(Optional.of(it));
        return it;
    }

    // ── детали ──────────────────────────────────────────────

    @Test
    void createItem_forcesInStockStatus() {
        PartItem data = new PartItem();
        data.setTitle("RAM 8GB");
        data.setStatus("SOLD"); // попытка навязать статус игнорируется

        PartItem created = service.createItem(data);

        assertThat(created.getStatus()).isEqualTo("IN_STOCK");
        assertThat(created.getTitle()).isEqualTo("RAM 8GB");
    }

    @Test
    void getAllItems_attachesPreviewFromNewestPhoto() {
        PartItem it = new PartItem();
        it.setId(5L);
        when(itemRepository.findAllByOrderByCreatedAtDesc()).thenReturn(List.of(it));

        PartItemPhoto photo = new PartItemPhoto();
        photo.setId(77L);
        photo.setItem(it);
        when(photoRepository.findByItem_IdInOrderByCreatedAtDescIdDesc(List.of(5L)))
                .thenReturn(List.of(photo));

        List<PartItem> items = service.getAllItems(null);

        assertThat(items).hasSize(1);
        assertThat(items.get(0).getPreviewUrl()).isEqualTo("/api/parts/5/photos/77/raw");
    }

    @Test
    void getAllItems_leavesPreviewEmptyWhenNoPhotos() {
        PartItem it = new PartItem();
        it.setId(6L);
        when(itemRepository.findAllByOrderByCreatedAtDesc()).thenReturn(List.of(it));

        List<PartItem> items = service.getAllItems(null);

        assertThat(items).hasSize(1);
        assertThat(items.get(0).getPreviewUrl()).isNull();
    }

    @Test
    void sellItem_setsSoldStatusAndDefaultsDateToNow() {
        item(1L, "IN_STOCK");

        PartItem sold = service.sellItem(1L, Money.of(1500), null);

        assertThat(sold.getStatus()).isEqualTo("SOLD");
        assertThat(sold.getSalePrice()).isEqualByComparingTo(Money.of(1500.0));
        assertThat(sold.getSaleDate()).isNotNull();
    }

    @Test
    void sellItem_rejectsNullPrice() {
        item(1L, "IN_STOCK");
        assertThatThrownBy(() -> service.sellItem(1L, null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void sellItem_rejectsItemThatBelongsToALot() {
        PartItem it = item(1L, "IN_STOCK");
        PartLot lot = new PartLot("Сборка ПК");
        lot.setId(3L);
        it.setLot(lot);

        assertThatThrownBy(() -> service.sellItem(1L, Money.of(1000), null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("лот");
    }

    // ── лоты ────────────────────────────────────────────────

    @Test
    void createLot_requiresTitleAndAtLeastTwoItems() {
        assertThatThrownBy(() -> service.createLot("  ", List.of(1L, 2L)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.createLot("Лот", List.of(1L)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.createLot("Лот", null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void createLot_assignsEveryItemToTheNewLot() {
        PartItem a = item(1L, "IN_STOCK");
        PartItem b = item(2L, "IN_STOCK");
        when(lotRepository.save(any(PartLot.class))).thenAnswer(i -> {
            PartLot l = i.getArgument(0);
            l.setId(10L);
            return l;
        });

        PartLot lot = service.createLot("Ноутбук на запчасти", List.of(1L, 2L));

        assertThat(a.getLot()).isSameAs(lot);
        assertThat(b.getLot()).isSameAs(lot);
    }

    @Test
    void createLot_rejectsItemAlreadyInAnotherLot() {
        PartItem a = item(1L, "IN_STOCK");
        item(2L, "IN_STOCK");
        PartLot otherLot = new PartLot("Другой");
        otherLot.setId(99L);
        a.setLot(otherLot);
        when(lotRepository.save(any(PartLot.class))).thenAnswer(i -> {
            PartLot l = i.getArgument(0);
            l.setId(10L);
            return l;
        });

        assertThatThrownBy(() -> service.createLot("Новый", List.of(1L, 2L)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("другом лоте");
    }

    @Test
    void sellLot_marksLotAndEveryItemSoldWithSameDate() {
        PartLot lot = new PartLot("Лот");
        lot.setId(5L);
        when(lotRepository.findById(5L)).thenReturn(Optional.of(lot));
        PartItem a = new PartItem(); a.setId(1L); a.setStatus("IN_STOCK");
        PartItem b = new PartItem(); b.setId(2L); b.setStatus("IN_STOCK");
        when(itemRepository.findByLot_Id(5L)).thenReturn(List.of(a, b));

        LocalDateTime when = LocalDateTime.of(2026, 5, 1, 12, 0);
        PartLot sold = service.sellLot(5L, Money.of(9000), when);

        assertThat(sold.getStatus()).isEqualTo("SOLD");
        assertThat(sold.getSalePrice()).isEqualByComparingTo(Money.of(9000.0));
        assertThat(a.getStatus()).isEqualTo("SOLD");
        assertThat(a.getSaleDate()).isEqualTo(when);
        assertThat(b.getSaleDate()).isEqualTo(when);
    }

    @Test
    void sellLot_rejectsEmptyLot() {
        PartLot lot = new PartLot("Пустой");
        lot.setId(5L);
        when(lotRepository.findById(5L)).thenReturn(Optional.of(lot));
        when(itemRepository.findByLot_Id(5L)).thenReturn(List.of());

        assertThatThrownBy(() -> service.sellLot(5L, Money.of(100), null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void disbandLot_detachesItemsAndDeletesLot_unlessSold() {
        PartLot lot = new PartLot("Лот");
        lot.setId(5L);
        lot.setStatus("IN_STOCK");
        when(lotRepository.findById(5L)).thenReturn(Optional.of(lot));
        PartItem a = new PartItem(); a.setId(1L);
        a.setLot(lot);
        when(itemRepository.findByLot_Id(5L)).thenReturn(List.of(a));

        service.disbandLot(5L);

        assertThat(a.getLot()).isNull();
        org.mockito.Mockito.verify(lotRepository).delete(lot);
    }

    @Test
    void disbandLot_rejectsSoldLot() {
        PartLot lot = new PartLot("Лот");
        lot.setId(5L);
        lot.setStatus("SOLD");
        when(lotRepository.findById(5L)).thenReturn(Optional.of(lot));

        assertThatThrownBy(() -> service.disbandLot(5L))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // ── бюджет ──────────────────────────────────────────────

    @Test
    void getBudget_lazilyCreatesTheSingletonRow() {
        when(budgetRepository.findById(1L)).thenReturn(Optional.empty());
        when(budgetRepository.save(any(PartsBudget.class))).thenAnswer(i -> i.getArgument(0));

        PartsBudget b = service.getBudget();

        assertThat(b).isNotNull();
        assertThat(b.getStartingAmount()).isEqualByComparingTo(Money.of(0.0));
    }

    // Статистика склада считается агрегатными запросами — проверяется на
    // настоящей БД в PartsStatisticsQueryTest, а не на моках.

    // ── детали в заказах ────────────────────────────────────

    @Test
    void useInOrder_marksUsedAtCostAndRemembersOrder() {
        PartItem it = item(1L, "IN_STOCK");
        it.setPurchasePrice(Money.of(1999.99));

        PartItem used = service.useInOrder(1L, 42L);

        assertThat(used.getStatus()).isEqualTo("USED");
        assertThat(used.getUsedOrderId()).isEqualTo(42L);
        assertThat(used.getSalePrice()).as("передача по себестоимости").isEqualByComparingTo("1999.99");
        assertThat(used.getSaleDate()).isNotNull();
    }

    @Test
    void useInOrder_isIdempotentForSameOrderButRejectsOtherOrder() {
        PartItem it = item(1L, "USED");
        it.setUsedOrderId(42L);

        assertThat(service.useInOrder(1L, 42L)).isSameAs(it);
        assertThatThrownBy(() -> service.useInOrder(1L, 43L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("не на складе");
    }

    @Test
    void useInOrder_rejectsItemInLot() {
        PartItem it = item(1L, "IN_STOCK");
        it.setLot(new PartLot("Сборка"));

        assertThatThrownBy(() -> service.useInOrder(1L, 42L)).hasMessageContaining("лот");
    }

    @Test
    void releaseFromOrder_returnsItemToStock() {
        PartItem it = item(1L, "USED");
        it.setUsedOrderId(42L);
        it.setSalePrice(Money.of(100));
        it.setSaleDate(LocalDateTime.now());

        service.releaseFromOrder(1L);

        assertThat(it.getStatus()).isEqualTo("IN_STOCK");
        assertThat(it.getUsedOrderId()).isNull();
        assertThat(it.getSalePrice()).isNull();
        assertThat(it.getSaleDate()).isNull();
    }

    @Test
    void releaseFromOrder_leavesSoldItemAlone() {
        PartItem it = item(1L, "SOLD");
        service.releaseFromOrder(1L);
        assertThat(it.getStatus()).isEqualTo("SOLD");
    }

    @Test
    void deleteItem_andSellItem_rejectItemStandingInAnOrder() {
        item(1L, "USED");
        assertThatThrownBy(() -> service.deleteItem(1L)).hasMessageContaining("в заказе");
        assertThatThrownBy(() -> service.sellItem(1L, Money.of(100), null)).hasMessageContaining("в заказ");
    }

    @Test
    void sellItem_rejectsNegativePrice() {
        item(1L, "IN_STOCK");
        assertThatThrownBy(() -> service.sellItem(1L, Money.of(-1), null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // ── постраничный список (parts.js: категория «Продано») ────

    @Test
    void getItemsPage_defaultsBlankStatusToSoldIncludingUsedInOrders() {
        org.springframework.data.domain.Pageable pageable = org.springframework.data.domain.PageRequest.of(0, 20);
        org.springframework.data.domain.Page<PartItem> page = new org.springframework.data.domain.PageImpl<>(List.of());
        when(itemRepository.findByStatusIn(org.mockito.ArgumentMatchers.eq(List.of("SOLD", "USED")), any())).thenReturn(page);

        org.springframework.data.domain.Page<PartItem> result = service.getItemsPage(null, pageable);

        assertThat(result).isSameAs(page);
        org.mockito.Mockito.verify(itemRepository).findByStatusIn(List.of("SOLD", "USED"), pageable);
    }

    @Test
    void getItemsPage_normalizesStatusToUpperCase() {
        org.springframework.data.domain.Pageable pageable = org.springframework.data.domain.PageRequest.of(0, 20);
        org.springframework.data.domain.Page<PartItem> page = new org.springframework.data.domain.PageImpl<>(List.of());
        when(itemRepository.findByStatus(org.mockito.ArgumentMatchers.eq("IN_STOCK"), any())).thenReturn(page);

        service.getItemsPage("in_stock", pageable);

        org.mockito.Mockito.verify(itemRepository).findByStatus("IN_STOCK", pageable);
    }
}
