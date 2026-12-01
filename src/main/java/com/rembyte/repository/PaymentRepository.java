package com.rembyte.repository;

import com.rembyte.model.Payment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface PaymentRepository extends JpaRepository<Payment, Long> {
    List<Payment> findByOrderId(Long orderId);
    List<Payment> findByOrderIdOrderByPaymentDateDesc(Long orderId);
    List<Payment> findByPaymentDateBetween(LocalDateTime start, LocalDateTime end);
    long deleteByOrderId(Long orderId);

    /** [способ оплаты, кол-во платежей, сумма] — поступления за период по дате платежа. */
    @Query("SELECT p.method, COUNT(p), SUM(p.amount) FROM Payment p " +
           "WHERE p.paymentDate BETWEEN :from AND :to GROUP BY p.method")
    List<Object[]> totalsByMethod(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);
}

