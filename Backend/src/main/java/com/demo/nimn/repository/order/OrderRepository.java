package com.demo.nimn.repository.order;

import com.demo.nimn.entity.order.Order;
import com.demo.nimn.enums.OrderStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface OrderRepository extends JpaRepository<Order, String> {

    // 이번 주에 주문한 모든 유저 조회
    @Query("SELECT DISTINCT o.purchaser FROM Order o WHERE o.createdAt >= :startDate AND o.createdAt <= :endDate")
    List<String> findPurchasersThisWeek(@Param("startDate") LocalDateTime startDate, @Param("endDate") LocalDateTime endDate);

    // 이번 주에 주문했지만 아직 결제하지 않은 유저 조회
    @Query("SELECT DISTINCT o.purchaser FROM Order o WHERE o.createdAt >= :startDate AND o.createdAt <= :endDate AND o.status = 'PENDING'")
    List<String> findUnpaidPurchasersThisWeek(@Param("startDate") LocalDateTime startDate, @Param("endDate") LocalDateTime endDate);

    // 주문이 from 상태일 때만 to로 바꾼다. 동시 요청 중 하나만 1을 받는다 (#12).
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Order o SET o.status = :to WHERE o.id = :id AND o.status = :from")
    int changeStatus(@Param("id") String id, @Param("from") OrderStatus from, @Param("to") OrderStatus to);
}