package com.demo.nimn.entity.payment;

import com.demo.nimn.enums.PaymentStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

@Entity
@Table(name = "t_payment", uniqueConstraints = @UniqueConstraint(name = "uk_payment_uid", columnNames = "uid"))
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Data
public class Payment {
    // 주문에 반영된 결제는 PAY_{주문ID}, 환불한 결제는 REFUND_{PG 결제번호}다.
    @Id
    private String id;

    // PG 결제번호(imp_uid). 한 결제는 한 번만 기록한다 (#12).
    @Column(updatable = false)
    private String uid;

    @Column(updatable = false)
    private String orderId;

    // null은 상태 열이 생기기 전의 기록으로, 모두 주문에 반영된 결제(PAID)다.
    @Enumerated(EnumType.STRING)
    private PaymentStatus status;

    @Column(updatable = false)
    private String purchaser;

    @Column(updatable = false)
    private Long totalPrice;

    @Column(updatable = false)
    private Long weeklyDietId;

    @CreationTimestamp
    @Column(updatable = false)
    private LocalDateTime createdAt;
}