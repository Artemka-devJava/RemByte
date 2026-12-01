package com.rembyte.repository;

import com.rembyte.model.OrderEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface OrderEventRepository extends JpaRepository<OrderEvent, Long> {

    List<OrderEvent> findByOrderIdOrderByCreatedAtDescIdDesc(Long orderId);

    @Modifying
    @Query("DELETE FROM OrderEvent e WHERE e.orderId = :orderId")
    void deleteByOrderId(@Param("orderId") Long orderId);
}
