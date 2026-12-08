package com.demo.nimn.service.payment;

import com.demo.nimn.dto.diet.WeeklyDietDTO;
import com.demo.nimn.entity.order.Order;
import com.demo.nimn.entity.payment.Payment;
import com.demo.nimn.enums.OrderStatus;
import com.demo.nimn.enums.PaymentStatus;
import com.demo.nimn.repository.order.OrderRepository;
import com.demo.nimn.repository.payment.PaymentRepository;
import com.demo.nimn.service.diet.DietService;
import com.demo.nimn.service.review.ReviewService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/**
 * 결제 확인 결과를 DB에 반영하는 짧은 트랜잭션들 (#12).
 * PG 호출은 이 트랜잭션들 밖(PaymentServiceImpl)에서 하므로, PG 응답을 기다리는 동안 DB 연결과 잠금을 잡지 않는다.
 */
@Service
public class PaymentRecordService {
    private final OrderRepository orderRepository;
    private final PaymentRepository paymentRepository;
    private final DietService dietService;
    private final ReviewService reviewService;

    public PaymentRecordService(OrderRepository orderRepository,
                                PaymentRepository paymentRepository,
                                DietService dietService,
                                ReviewService reviewService) {
        this.orderRepository = orderRepository;
        this.paymentRepository = paymentRepository;
        this.dietService = dietService;
        this.reviewService = reviewService;
    }

    /**
     * 결제 대기 중인 주문을 결제 완료로 바꾸고 결제를 기록한다. 둘은 함께 커밋된다.
     * 주문이 결제 대기 상태가 아니면(이미 결제·취소됨) 아무것도 바꾸지 않고 빈 값을 돌려준다.
     */
    @Transactional
    public Optional<Payment> markPaid(Order order, String paymentUid, long amount) {
        if (orderRepository.changeStatus(order.getId(), OrderStatus.PENDING, OrderStatus.PAID) == 0) {
            return Optional.empty();
        }
        String paymentId = "PAY_" + order.getId();
        // 결제 ID를 직접 넣으므로 save는 merge로 동작한다. 같은 ID의 기록이 남아 있으면 덮어쓰지 않고 실패시켜 주문 변경도 되돌린다.
        if (paymentRepository.existsById(paymentId)) {
            throw new IllegalStateException("결제 대기 주문에 이미 결제 기록이 있음: " + paymentId);
        }
        return Optional.of(paymentRepository.saveAndFlush(payment(order, paymentId, paymentUid, amount, PaymentStatus.PAID)));
    }

    /**
     * 결제 완료 주문에 정상 결제 기록(PAY_{주문ID})이 없으면 그 기록을 다시 만든다.
     * 주문을 결제 완료로 바꿀 때 정상 결제 기록을 같은 트랜잭션으로 저장하므로, 이 상태는 기록이 나중에 지워졌을 때만 생긴다.
     * 이때 같은 결제를 다시 확인하면 이중 결제로 보고 환불하지 않고, 지워진 기록을 되살린다.
     */
    @Transactional
    public Optional<Payment> restoreDeletedPaid(Order order, String paymentUid, long amount) {
        OrderStatus current = orderRepository.findById(order.getId()).map(Order::getStatus).orElse(null);
        String paymentId = "PAY_" + order.getId();
        if (current != OrderStatus.PAID || paymentRepository.existsById(paymentId)) {
            return Optional.empty();
        }
        return Optional.of(paymentRepository.saveAndFlush(payment(order, paymentId, paymentUid, amount, PaymentStatus.PAID)));
    }

    /**
     * 주문에 반영하지 못한 결제를 환불 결과와 함께 기록한다. 같은 결제번호의 기록이 이미 있으면 그 기록을 돌려준다.
     * 이미 있는 기록이 환불 필요(REFUND_REQUIRED)인데 이번 요청의 환불이 성공했으면 환불 완료로 올린다.
     * 환불 완료 기록은 이후 실패 관측으로 되돌리지 않는다.
     * cancelPendingOrder면 결제 대기 중인 주문을 취소한다(금액이 다른 결제가 들어온 주문).
     */
    @Transactional
    public Payment recordRefund(Order order, String paymentUid, long amount, boolean refunded, boolean cancelPendingOrder) {
        Optional<Payment> existing = paymentRepository.findByUid(paymentUid);
        if (existing.isPresent()) {
            Payment recorded = existing.get();
            if (refunded && recorded.getStatus() == PaymentStatus.REFUND_REQUIRED) {
                recorded.setStatus(PaymentStatus.REFUNDED);
                return paymentRepository.saveAndFlush(recorded);
            }
            return recorded;
        }
        if (cancelPendingOrder) {
            orderRepository.changeStatus(order.getId(), OrderStatus.PENDING, OrderStatus.CANCELLED);
        }
        PaymentStatus status = refunded ? PaymentStatus.REFUNDED : PaymentStatus.REFUND_REQUIRED;
        // REFUND_{결제번호}는 결제번호(유일)에서 나오므로 위의 조회로 기존 기록이 없음을 확인했다.
        return paymentRepository.saveAndFlush(payment(order, "REFUND_" + paymentUid, paymentUid, amount, status));
    }

    /** 결제한 주간 식단의 빈 리뷰를 만든다. 결제와 다른 트랜잭션이라 실패해도 결제 기록은 남는다. */
    @Transactional
    public void createWeeklyDietReviews(Order order) {
        WeeklyDietDTO weeklyDiet = dietService.getWeeklyDietById(order.getWeeklyDietId());
        reviewService.createWeeklyDietReviews(weeklyDiet);
    }

    private static Payment payment(Order order, String id, String paymentUid, long amount, PaymentStatus status) {
        return Payment.builder()
                .id(id)
                .uid(paymentUid)
                .orderId(order.getId())
                .status(status)
                .purchaser(order.getPurchaser())
                .totalPrice(amount)
                .weeklyDietId(order.getWeeklyDietId())
                .build();
    }
}
