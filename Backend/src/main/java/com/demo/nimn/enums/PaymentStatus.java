package com.demo.nimn.enums;

/**
 * 결제 기록의 상태 (#12).
 * PAID만 주문에 반영된 결제이고, 나머지는 주문에 반영하지 못해 환불한(또는 환불해야 하는) 결제다.
 */
public enum PaymentStatus {
    PAID,
    REFUNDED,
    REFUND_REQUIRED
}
