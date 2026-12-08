package com.demo.nimn.service.payment;

import com.demo.nimn.exception.ErrorCode;
import com.demo.nimn.exception.CustomException;
import com.demo.nimn.dto.payment.*;
import com.demo.nimn.entity.order.Order;
import com.demo.nimn.entity.payment.*;
import com.demo.nimn.enums.PaymentStatus;
import com.demo.nimn.repository.payment.PaymentRepository;
import com.demo.nimn.service.order.OrderService;
import com.siot.IamportRestClient.exception.IamportResponseException;
import com.siot.IamportRestClient.request.CancelData;
import com.siot.IamportRestClient.response.IamportResponse;
import com.siot.IamportRestClient.IamportClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Service
public class PaymentServiceImpl implements PaymentService {
    private static final String PG_PAID = "paid";
    private static final String PG_CANCELLED = "cancelled";
    private static final String CURRENCY = "KRW";

    private final PaymentRepository paymentRepository;
    private final OrderService orderService;
    private final PaymentRecordService paymentRecordService;
    private final IamportClient iamportClient;
    private final Logger logger = LoggerFactory.getLogger(PaymentServiceImpl.class);

    public PaymentServiceImpl(PaymentRepository paymentRepository,
                              OrderService orderService,
                              PaymentRecordService paymentRecordService,
                              IamportClient iamportClient) {
        this.paymentRepository = paymentRepository;
        this.orderService = orderService;
        this.paymentRecordService = paymentRecordService;
        this.iamportClient = iamportClient;
    }

    /**
     * PG 결제를 확인해 주문에 반영한다 (#12).
     * 이 메서드에는 트랜잭션이 없다. PG 조회·환불은 DB 트랜잭션 밖에서 하고, DB 반영은 PaymentRecordService의 짧은 트랜잭션으로 한다.
     * 같은 결제번호로 다시 요청하면 PG를 다시 부르지 않고 기록된 결과를 그대로 돌려준다.
     */
    @Override
    public PaymentDTO createImportPayment(PaymentRequestDTO request, String ownerEmail) {
        String paymentUid = request.getPaymentUid();
        if (paymentUid == null || paymentUid.isBlank() || request.getOrderId() == null || request.getOrderId().isBlank()) {
            throw new CustomException(ErrorCode.INVALID_INPUT);
        }
        // 주문내역 조회: 본인 주문만 결제한다. 외부 결제 조회보다 먼저 확인한다 (#8).
        Order order = orderService.getOrder(request.getOrderId());
        if (!ownerEmail.equals(order.getPurchaser())) {
            throw new CustomException(ErrorCode.RESOURCE_NOT_FOUND);
        }

        Optional<Payment> recorded = paymentRepository.findByUid(paymentUid);
        if (recorded.isPresent()) {
            return replay(recorded.get(), order);
        }

        com.siot.IamportRestClient.response.Payment pgPayment = findPgPayment(paymentUid);
        // 금액이 같은 다른 주문의 결제를 이 주문에 연결하지 못하게 PG 주문번호를 대조한다. 남의 결제일 수 있어 환불하지 않는다.
        if (!order.getId().equals(pgPayment.getMerchantUid())) {
            logger.warn("결제의 주문번호가 요청한 주문과 다름: order={}", order.getId());
            throw new CustomException(ErrorCode.PAYMENT_VERIFICATION_FAILED);
        }
        if (!PG_PAID.equals(pgPayment.getStatus())) {
            throw new CustomException(ErrorCode.PAYMENT_NOT_COMPLETED);
        }

        BigDecimal pgAmount = pgPayment.getAmount();
        long amount = pgAmount == null ? 0L : pgAmount.longValue();
        boolean amountMatches = pgAmount != null && CURRENCY.equals(pgPayment.getCurrency())
                && pgAmount.compareTo(BigDecimal.valueOf(order.getTotalPrice())) == 0;
        if (!amountMatches) {
            logger.warn("결제 금액·통화가 주문과 다름: order={}, currency={}", order.getId(), pgPayment.getCurrency());
            return refundAndRecord(order, paymentUid, amount, true);
        }

        Optional<Payment> paid;
        try {
            paid = paymentRecordService.markPaid(order, paymentUid, amount);
        } catch (DataIntegrityViolationException e) {
            // 같은 결제번호가 동시에 기록됐다. 먼저 기록된 결과를 따른다.
            return replay(recordedOrThrow(paymentUid, e), order);
        } catch (RuntimeException e) {
            // PG에서는 결제됐는데 DB 반영이 실패했다. 주문은 결제 대기 그대로라 같은 요청으로 다시 확인하면 반영된다.
            logger.error("PG 결제 확인 후 DB 기록 실패, 재확인 필요: uid={}, order={}", paymentUid, order.getId(), e);
            throw new CustomException(ErrorCode.PAYMENT_RECORD_FAILED);
        }
        if (paid.isPresent()) {
            createWeeklyDietReviews(order);
            return convertToPaymentDTO(paid.get());
        }

        // 주문이 이미 결제·취소되었다. 같은 결제번호의 동시 요청이 먼저 반영했다면 그 결과를 돌려주고,
        // 아니면 이 결제는 이중 결제(또는 취소된 주문의 결제)이므로 환불한다.
        recorded = paymentRepository.findByUid(paymentUid);
        if (recorded.isPresent()) {
            return replay(recorded.get(), order);
        }
        // 결제 완료 주문인데 정상 결제 기록이 없으면 기록이 지워진 것이다. 이 결제를 환불하지 않고 기록을 되살린다.
        Optional<Payment> restored;
        try {
            restored = paymentRecordService.restoreDeletedPaid(order, paymentUid, amount);
        } catch (DataIntegrityViolationException e) {
            // 다른 요청이 먼저 기록을 되살렸다. 같은 결제번호면 그 결과를 따르고, 아니면 아래에서 이중 결제로 처리한다.
            recorded = paymentRepository.findByUid(paymentUid);
            if (recorded.isPresent()) {
                return replay(recorded.get(), order);
            }
            restored = Optional.empty();
        } catch (RuntimeException e) {
            logger.error("지워진 결제 기록 복원 실패, 재확인 필요: uid={}, order={}", paymentUid, order.getId(), e);
            throw new CustomException(ErrorCode.PAYMENT_RECORD_FAILED);
        }
        if (restored.isPresent()) {
            logger.warn("지워진 결제 기록을 다시 만듦: uid={}, order={}", paymentUid, order.getId());
            return convertToPaymentDTO(restored.get());
        }
        logger.warn("결제 대기 중이 아닌 주문에 결제가 들어옴: order={}", order.getId());
        return refundAndRecord(order, paymentUid, amount, false);
    }

    private com.siot.IamportRestClient.response.Payment findPgPayment(String paymentUid) {
        IamportResponse<com.siot.IamportRestClient.response.Payment> response;
        try {
            response = iamportClient.paymentByImpUid(paymentUid);
        } catch (IamportResponseException e) {
            if (e.getHttpStatusCode() == 404) {
                throw new CustomException(ErrorCode.PAYMENT_VERIFICATION_FAILED);
            }
            logger.error("PG 결제 조회 실패: status={}", e.getHttpStatusCode());
            throw new CustomException(ErrorCode.PAYMENT_GATEWAY_ERROR);
        } catch (IOException | RuntimeException e) {
            logger.error("PG 결제 조회 실패: {}", e.getClass().getSimpleName());
            throw new CustomException(ErrorCode.PAYMENT_GATEWAY_ERROR);
        }
        if (response == null || response.getResponse() == null) {
            throw new CustomException(ErrorCode.PAYMENT_VERIFICATION_FAILED);
        }
        return response.getResponse();
    }

    /** 주문에 반영할 수 없는 결제를 환불하고 결과를 기록한 뒤, 기록된 상태에 맞는 오류로 끝낸다. */
    private PaymentDTO refundAndRecord(Order order, String paymentUid, long amount, boolean cancelPendingOrder) {
        boolean refunded = refund(paymentUid);
        Payment record;
        try {
            record = paymentRecordService.recordRefund(order, paymentUid, amount, refunded, cancelPendingOrder);
        } catch (DataIntegrityViolationException e) {
            // 같은 결제번호가 동시에 기록됐다. 다시 기록하면 기존 기록을 찾아 이번 환불 결과를 반영한다.
            record = recordRefundAfterConflict(order, paymentUid, amount, refunded, cancelPendingOrder, e);
        } catch (RuntimeException e) {
            // PG 환불은 이미 처리(또는 실패)됐는데 기록이 남지 않았다. 다시 요청해도 PG 상태로는 알 수 없으므로 로그로 수동 대조한다.
            logger.error("PG 환불 처리 후 DB 기록 실패, 수동 대조 필요: uid={}, order={}, refunded={}", paymentUid, order.getId(), refunded, e);
            throw new CustomException(ErrorCode.PAYMENT_RECORD_FAILED);
        }
        return replay(record, order);
    }

    private Payment recordRefundAfterConflict(Order order, String paymentUid, long amount, boolean refunded,
                                              boolean cancelPendingOrder, DataIntegrityViolationException conflict) {
        try {
            return paymentRecordService.recordRefund(order, paymentUid, amount, refunded, cancelPendingOrder);
        } catch (RuntimeException e) {
            logger.error("PG 환불 처리 후 DB 기록 실패, 수동 대조 필요: uid={}, order={}, refunded={}", paymentUid, order.getId(), refunded, e);
            conflict.addSuppressed(e);
            throw new CustomException(ErrorCode.PAYMENT_RECORD_FAILED);
        }
    }

    private boolean refund(String paymentUid) {
        try {
            IamportResponse<com.siot.IamportRestClient.response.Payment> response =
                    iamportClient.cancelPaymentByImpUid(new CancelData(paymentUid, true));
            if (response != null && response.getCode() == 0 && response.getResponse() != null) {
                return true;
            }
            logger.warn("PG 환불 응답 실패: uid={}, code={}", paymentUid, response == null ? null : response.getCode());
        } catch (IamportResponseException | IOException | RuntimeException e) {
            logger.warn("PG 환불 요청 실패: uid={}, error={}", paymentUid, e.getClass().getSimpleName());
        }
        // 동시 요청이 먼저 환불했으면 PG는 "이미 취소됨"으로 답한다. 실제 상태를 다시 확인해 환불 필요로 잘못 남기지 않는다.
        if (isCancelledAtPg(paymentUid)) {
            return true;
        }
        logger.error("PG 환불 실패, 수동 처리 필요: uid={}", paymentUid);
        return false;
    }

    private boolean isCancelledAtPg(String paymentUid) {
        try {
            IamportResponse<com.siot.IamportRestClient.response.Payment> response = iamportClient.paymentByImpUid(paymentUid);
            return response != null && response.getResponse() != null && PG_CANCELLED.equals(response.getResponse().getStatus());
        } catch (IamportResponseException | IOException | RuntimeException e) {
            return false;
        }
    }

    /** 이미 기록된 결제의 결과를 다시 알린다. 다른 주문·회원의 결제번호면 연결하지 않는다. */
    private PaymentDTO replay(Payment payment, Order order) {
        if (!order.getId().equals(payment.getOrderId()) || !order.getPurchaser().equals(payment.getPurchaser())) {
            throw new CustomException(ErrorCode.PAYMENT_VERIFICATION_FAILED);
        }
        PaymentStatus status = statusOf(payment);
        if (status == PaymentStatus.REFUNDED) {
            throw new CustomException(ErrorCode.PAYMENT_REFUNDED);
        }
        if (status == PaymentStatus.REFUND_REQUIRED) {
            throw new CustomException(ErrorCode.PAYMENT_REFUND_REQUIRED);
        }
        return convertToPaymentDTO(payment);
    }

    private Payment recordedOrThrow(String paymentUid, DataIntegrityViolationException cause) {
        return paymentRepository.findByUid(paymentUid).orElseThrow(() -> cause);
    }

    // 리뷰 생성이 실패해도 결제는 유지한다. 결제와 다른 트랜잭션이므로 결제 기록이 함께 롤백되지 않는다.
    private void createWeeklyDietReviews(Order order) {
        try {
            paymentRecordService.createWeeklyDietReviews(order);
        } catch (RuntimeException e) {
            logger.error("결제 후 리뷰 생성 실패, 결제는 유지: order={}", order.getId(), e);
        }
    }

    @Override
    public PaymentDTO getPaymentByPaymentId(String paymentId, String ownerEmail) {
        Payment payment = paymentRepository.findById(paymentId)
                .filter(found -> ownerEmail.equals(found.getPurchaser()))
                .orElseThrow(() -> new CustomException(ErrorCode.RESOURCE_NOT_FOUND));

        return convertToPaymentDTO(payment);
    }

    @Override
    public List<PaymentDTO> getPaymentByPurchaser(String purchaser) {
        // 회원의 결제 내역에는 주문에 반영된 결제만 보인다. 환불한 결제는 관리자 목록에서 확인한다 (#12).
        List<Payment> paymentEntities = paymentRepository.findByPurchaser(purchaser).stream()
                .filter(payment -> statusOf(payment) == PaymentStatus.PAID)
                .toList();

        return convertToPaymentDTOList(paymentEntities);
    }

    @Override
    public List<String> getUnpaidPurchasersInWeek(LocalDate targetDate) {
        // targetDate가 포함된 주의 월요일 00:00:00 계산
        LocalDateTime startOfWeek = targetDate.with(java.time.DayOfWeek.MONDAY).atStartOfDay();
        // 해당 주의 일요일 23:59:59 계산
        LocalDateTime endOfWeek = startOfWeek.plusDays(6).withHour(23).withMinute(59).withSecond(59);

        return orderService.getUnpaidPurchasersThisWeek(startOfWeek, endOfWeek);
    }

    @Override
    public List<String> getPurchasersThisWeek() {
        return getUnpaidPurchasersInWeek(LocalDate.now());
    }

    @Override
    public List<PaymentDTO> getAllPayments(){
        List<Payment> payments = paymentRepository.findAllByOrderByCreatedAtDesc();

        return convertToPaymentDTOList(payments);
    }

    @Override
    public Boolean deletePayment(String paymentId) {
        paymentRepository.deleteById(paymentId);

        return !paymentRepository.existsById(paymentId);
    }

    // 상태 열이 생기기 전의 기록(null)은 모두 주문에 반영된 결제였다.
    private static PaymentStatus statusOf(Payment payment) {
        return payment.getStatus() == null ? PaymentStatus.PAID : payment.getStatus();
    }

    // Entity -> DTO 변환
    public PaymentDTO convertToPaymentDTO(Payment payment) {
        return PaymentDTO.builder()
                .id(payment.getId())
                .orderId(payment.getOrderId())
                .status(statusOf(payment))
                .purchaser(payment.getPurchaser())
                .weeklyDietId(payment.getWeeklyDietId())
                .uid(payment.getUid())
                .totalPrice(payment.getTotalPrice())
                .createdAt(payment.getCreatedAt())
                .build();
    }

    public List<PaymentDTO> convertToPaymentDTOList(List<Payment> paymentEntities) {
        List<PaymentDTO> paymentDTOList = new ArrayList<>();

        for (Payment payment : paymentEntities) {
            paymentDTOList.add(convertToPaymentDTO(payment));
        }

        return paymentDTOList;
    }
}
