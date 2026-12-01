package com.rembyte.repository;

import com.rembyte.model.Order;
import com.rembyte.service.OrderListItem;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface OrderRepository extends JpaRepository<Order, Long> {

    // client + lines (+услуга, +деталь) + мастер + устройство одним запросом
    // (у Order всего одна коллекция, cartesian product тут не грозит). Без
    // этого сериализация заказа в JSON (open-in-view=false) тянула бы связи
    // отдельными SELECT-ами (N+1) или падала с LazyInitializationException.

    @Override
    @EntityGraph(attributePaths = {"client", "lines", "lines.service", "lines.partItem", "assignee", "device"})
    List<Order> findAll();

    @Override
    @EntityGraph(attributePaths = {"client", "lines", "lines.service", "lines.partItem", "assignee", "device"})
    Optional<Order> findById(Long id);

    @EntityGraph(attributePaths = {"client", "lines", "lines.service", "lines.partItem", "assignee", "device"})
    Optional<Order> findByOrderNumber(String orderNumber);

    @EntityGraph(attributePaths = {"client", "lines", "lines.service", "lines.partItem", "assignee", "device"})
    List<Order> findByClientId(Long clientId);

    List<Order> findByStatus(String status);
    List<Order> findByCreatedAtBetween(LocalDateTime start, LocalDateTime end);

    long countByStatusIn(Collection<String> statuses);

    /** Общая часть SELECT для списочных проекций {@link OrderListItem}. */
    String LIST_ITEM = "SELECT new com.rembyte.service.OrderListItem(" +
            "o.id, o.orderNumber, c.id, c.name, o.status, o.deviceDescription, " +
            "o.totalPrice, o.paidAmount, o.materialCost, o.createdAt, " +
            "o.dueDate, a.id, COALESCE(a.displayName, a.username), c.phone) " +
            "FROM Order o JOIN o.client c LEFT JOIN o.assignee a LEFT JOIN o.device d ";

    String LIST_FILTER =
            "WHERE (:status = '' OR o.status = :status) " +
            "AND (:assigneeId IS NULL OR a.id = :assigneeId) " +
            "AND (:overdue = false OR (o.dueDate < :today AND o.status IN ('NEW','IN_PROGRESS','WAITING_FOR_PARTS'))) " +
            "AND (:from IS NULL OR o.createdAt >= :from) " +
            "AND (:to IS NULL OR o.createdAt <= :to) " +
            "AND (:q = '' " +
            "     OR lower(o.orderNumber) LIKE lower(concat('%', :q, '%')) " +
            "     OR lower(c.name) LIKE lower(concat('%', :q, '%')) " +
            "     OR c.phone LIKE concat('%', :q, '%') " +
            "     OR lower(d.serialNumber) LIKE lower(concat('%', :q, '%')) " +
            "     OR lower(d.model) LIKE lower(concat('%', :q, '%'))) ";

    /**
     * Списочный вид для /api/orders/page: проекция без строк заказа (список
     * их не показывает — см. orders.js), поэтому пагинация тут не встречается
     * с фетчем коллекции (Hibernate иначе не смог бы сделать LIMIT/OFFSET на
     * уровне SQL при join-fetch коллекции). Поиск — по номеру, клиенту,
     * телефону, модели и серийному номеру устройства.
     */
    @Query(value = LIST_ITEM + LIST_FILTER,
           countQuery = "SELECT COUNT(o) FROM Order o JOIN o.client c LEFT JOIN o.assignee a LEFT JOIN o.device d " + LIST_FILTER)
    Page<OrderListItem> searchOrders(@Param("status") String status,
                                     @Param("q") String q,
                                     @Param("assigneeId") Long assigneeId,
                                     @Param("overdue") boolean overdue,
                                     @Param("today") LocalDate today,
                                     @Param("from") LocalDateTime from,
                                     @Param("to") LocalDateTime to,
                                     Pageable pageable);

    /** Должники: готовые/завершённые заказы с остатком, самые крупные сверху. */
    @Query(LIST_ITEM + "WHERE o.status IN ('READY','COMPLETED') AND (o.totalPrice - o.paidAmount) > 0.009 " +
           "ORDER BY (o.totalPrice - o.paidAmount) DESC")
    List<OrderListItem> findUnpaid(Pageable pageable);

    /** Просроченные: срок прошёл, заказ ещё в работе. Самые давние сверху. */
    @Query(LIST_ITEM + "WHERE o.dueDate < :today AND o.status IN ('NEW','IN_PROGRESS','WAITING_FOR_PARTS') " +
           "ORDER BY o.dueDate ASC, o.id ASC")
    List<OrderListItem> findOverdue(@Param("today") LocalDate today, Pageable pageable);

    // ── Агрегаты для статистики и дашборда (считает БД, а не Java) ──

    /** [кол-во, сумма заказов, оплачено, расходники, завершено] за период. */
    @Query("SELECT COUNT(o), SUM(o.totalPrice), SUM(o.paidAmount), SUM(o.materialCost), " +
           "SUM(CASE WHEN o.status = 'COMPLETED' THEN 1 ELSE 0 END) " +
           "FROM Order o WHERE o.createdAt BETWEEN :from AND :to")
    List<Object[]> periodTotals(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    /** Себестоимость деталей со склада в заказах периода. */
    @Query("SELECT SUM(pi.purchasePrice * l.quantity) FROM OrderLine l JOIN l.partItem pi JOIN l.order o " +
           "WHERE o.createdAt BETWEEN :from AND :to")
    BigDecimal partsCostBetween(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    /** [id мастера, имя, логин, заказов, завершено, сумма, оплачено] по мастерам за период. */
    @Query("SELECT a.id, a.displayName, a.username, COUNT(o), " +
           "SUM(CASE WHEN o.status = 'COMPLETED' THEN 1 ELSE 0 END), SUM(o.totalPrice), SUM(o.paidAmount) " +
           "FROM Order o LEFT JOIN o.assignee a WHERE o.createdAt BETWEEN :from AND :to " +
           "GROUP BY a.id, a.displayName, a.username")
    List<Object[]> statsByAssignee(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    /** [id клиента, заказов, оборот, долг] — для выгрузки клиентов. */
    @Query("SELECT c.id, COUNT(o), SUM(o.totalPrice), " +
           "SUM(CASE WHEN o.totalPrice > o.paidAmount THEN o.totalPrice - o.paidAmount ELSE 0 END) " +
           "FROM Order o JOIN o.client c GROUP BY c.id")
    List<Object[]> totalsByClient();

    /** [статус, кол-во] — текущая загрузка. */
    @Query("SELECT o.status, COUNT(o) FROM Order o GROUP BY o.status")
    List<Object[]> countByStatus();

    /** [название позиции, сколько раз встречалась] — популярные услуги. */
    @Query("SELECT l.name, COUNT(l) FROM OrderLine l GROUP BY l.name ORDER BY COUNT(l) DESC")
    List<Object[]> popularLineNames(Pageable pageable);

    // ── Обслуживание связей ──

    @Modifying
    @Query("UPDATE Order o SET o.device = NULL WHERE o.device.id = :deviceId")
    int clearDevice(@Param("deviceId") Long deviceId);

    @Modifying
    @Query("UPDATE Order o SET o.assignee = NULL WHERE o.assignee.id = :userId")
    int clearAssignee(@Param("userId") Long userId);
}
