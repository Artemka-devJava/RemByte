package com.rembyte.repository;

import com.rembyte.model.PartItem;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface PartItemRepository extends JpaRepository<PartItem, Long> {

    // client + lot одним запросом: без этого PartItem.getLotTitle() (обычный
    // геттер, не защищён @JsonIgnore) лезет за LAZY lot при сериализации в
    // JSON — а с spring.jpa.open-in-view=false к этому моменту транзакция
    // уже закрыта → LazyInitializationException/"no session" на каждой
    // детали, которая состоит в лоте (GET /api/parts, /api/parts/{id},
    // /api/parts?status=...).
    @Override
    @EntityGraph(attributePaths = "lot")
    Optional<PartItem> findById(Long id);

    @EntityGraph(attributePaths = "lot")
    List<PartItem> findByStatusOrderByCreatedAtDesc(String status);

    @EntityGraph(attributePaths = "lot")
    List<PartItem> findAllByOrderByCreatedAtDesc();

    List<PartItem> findByLotIsNull();
    List<PartItem> findByLot_Id(Long lotId);

    /**
     * Постраничный список проданных деталей (parts.js: категория «🔴 Продано»)
     * — единственное место на странице «Комплектующие», где данные копятся
     * без ограничения (склад в наличии сгруппирован по категориям, полная
     * пагинация сломала бы эту группировку). @EntityGraph — lot тянется LAZY
     * (PartItem.getLotTitle() иначе N+1 на каждую деталь в лоте).
     */
    @EntityGraph(attributePaths = "lot")
    Page<PartItem> findByStatus(String status, Pageable pageable);

    /** То же, но по нескольким статусам (список «Продано» включает детали, ушедшие в заказы). */
    @EntityGraph(attributePaths = "lot")
    Page<PartItem> findByStatusIn(Collection<String> statuses, Pageable pageable);

    // ── Агрегаты для статистики (считает БД) ──

    @Query("SELECT SUM(i.purchasePrice) FROM PartItem i")
    BigDecimal sumPurchaseAll();

    @Query("SELECT SUM(i.purchasePrice) FROM PartItem i WHERE i.status = :status")
    BigDecimal sumPurchaseByStatus(@Param("status") String status);

    /** Выручка от деталей, проданных поштучно (не в лоте), за всё время. */
    @Query("SELECT SUM(i.salePrice) FROM PartItem i WHERE i.status = 'SOLD' AND i.lot IS NULL")
    BigDecimal sumStandaloneSalesAll();

    /** [кол-во, сумма закупки] за период по дате закупки. */
    @Query("SELECT COUNT(i), SUM(i.purchasePrice) FROM PartItem i WHERE i.purchaseDate BETWEEN :from AND :to")
    List<Object[]> purchasedBetween(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    /** [кол-во, выручка, прибыль] поштучных продаж за период. */
    @Query("SELECT COUNT(i), SUM(i.salePrice), SUM(i.salePrice - i.purchasePrice) FROM PartItem i " +
           "WHERE i.status = 'SOLD' AND i.lot IS NULL AND i.saleDate BETWEEN :from AND :to")
    List<Object[]> standaloneSoldBetween(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    /** [кол-во, себестоимость] деталей, поставленных в заказы за период. */
    @Query("SELECT COUNT(i), SUM(i.purchasePrice) FROM PartItem i " +
           "WHERE i.status = 'USED' AND i.saleDate BETWEEN :from AND :to")
    List<Object[]> usedBetween(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    /** Себестоимость деталей в лотах, проданных за период. */
    @Query("SELECT SUM(i.purchasePrice) FROM PartItem i JOIN i.lot l " +
           "WHERE l.status = 'SOLD' AND l.saleDate BETWEEN :from AND :to")
    BigDecimal lotCostSoldBetween(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);
}
