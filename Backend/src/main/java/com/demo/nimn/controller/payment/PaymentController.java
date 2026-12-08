package com.demo.nimn.controller.payment;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import com.demo.nimn.dto.auth.CustomUserDetails;
import com.demo.nimn.dto.payment.*;
import com.demo.nimn.service.payment.PaymentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@Tag(name = "결제 API", description = "아임포트 결제 검증 및 결제 내역 관리")
@RestController
@RequestMapping("/payment")
public class PaymentController {
    private final PaymentService paymentService;

    public PaymentController(PaymentService paymentService) {
        this.paymentService = paymentService;
    }

    @Operation(summary = "결제 내역 생성", description = "아임포트 결제 UID와 주문 ID를 받아 PG 결제를 확인하고 주문에 반영합니다.\n\n"
            + "PG 주문번호(merchant_uid)·결제 상태·금액·통화(KRW)를 주문과 대조합니다. "
            + "같은 결제 UID로 다시 요청하면 PG를 다시 부르지 않고 기록된 결과를 그대로 돌려줍니다.\n\n"
            + "금액이 다르거나 이미 결제·취소된 주문의 결제는 PG에서 환불하고 409 PAYMENT_REFUNDED로 답합니다. "
            + "환불이 실패하면 결제 기록을 REFUND_REQUIRED로 남기고 502 PAYMENT_REFUND_REQUIRED로 답합니다.")
    @ApiResponses(value = {
            @ApiResponse(
                    responseCode = "201",
                    description = "결제 확인 및 주문 반영 성공 (같은 결제의 재요청 포함)",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = PaymentDTO.class))
            ),
            @ApiResponse(responseCode = "400", description = "INVALID_INPUT(결제 UID·주문 ID 없음), PAYMENT_VERIFICATION_FAILED(PG에 없거나 다른 주문·회원의 결제, 환불하지 않음), PAYMENT_NOT_COMPLETED(결제 미완료)", content = @Content),
            @ApiResponse(responseCode = "404", description = "본인 소유가 아니거나 없는 주문 (RESOURCE_NOT_FOUND)", content = @Content),
            @ApiResponse(responseCode = "409", description = "PAYMENT_REFUNDED: 금액·통화가 다르거나 이미 결제·취소된 주문이라 이번 결제를 환불함", content = @Content),
            @ApiResponse(responseCode = "500", description = "PAYMENT_RECORD_FAILED: PG 확인·환불 뒤 DB 기록 실패(로그로 수동 대조). 결제 확인은 같은 요청으로 다시 시도하면 반영됨", content = @Content),
            @ApiResponse(responseCode = "502", description = "PAYMENT_GATEWAY_ERROR(PG 조회 실패, 주문은 그대로이며 다시 시도 가능), PAYMENT_REFUND_REQUIRED(환불 실패, 수동 처리 필요)", content = @Content)
    })
    @PostMapping("")
    public ResponseEntity<PaymentDTO> createPayment(@AuthenticationPrincipal CustomUserDetails principal,
                                                    @RequestBody PaymentRequestDTO paymentRequestDTO) {
        PaymentDTO created = paymentService.createImportPayment(paymentRequestDTO, principal.getUsername());
        return ResponseEntity.status(201).body(created);
    }

    @Operation(summary = "결제 내역 조회", description = "결제 ID를 통해 특정 결제 내역의 상세 정보를 조회합니다.")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "404", description = "본인 소유가 아니거나 없는 데이터 (RESOURCE_NOT_FOUND)", content = @Content),
            @ApiResponse(
                    responseCode = "200",
                    description = "결제 내역 조회 성공",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = PaymentDTO.class))
            ),
            @ApiResponse(
                    responseCode = "500",
                    description = "결제 내역을 찾을 수 없거나 서버 내부 오류",
                    content = @Content
            )
    })
    @GetMapping("/{paymentId}")
    public ResponseEntity<PaymentDTO> getPaymentByPaymentId(@AuthenticationPrincipal CustomUserDetails principal,
                                                            @Parameter(description = "조회할 결제 ID", required = true, example = "PAY_20241217143055ABC123")
                                                                @PathVariable("paymentId") String paymentId) {
        PaymentDTO payment = paymentService.getPaymentByPaymentId(paymentId, principal.getUsername());
        return ResponseEntity.ok(payment);
    }

    @Operation(summary = "내 결제 내역 조회", description = "로그인한 사용자의 결제 내역 중 주문에 반영된 결제(PAID)를 조회합니다.")
    @ApiResponses(value = {
            @ApiResponse(
                    responseCode = "200",
                    description = "사용자별 결제 내역 조회 성공 (결제 내역이 없어도 빈 배열 반환)",
                    content = @Content(mediaType = "application/json", schema = @Schema(type = "array", implementation = PaymentDTO.class))
            ),
            @ApiResponse(
                    responseCode = "500",
                    description = "서버 내부 오류",
                    content = @Content
            )
    })
    @GetMapping("")
    public ResponseEntity<List<PaymentDTO>> getPaymentByPurchaser(@AuthenticationPrincipal CustomUserDetails principal) {
        List<PaymentDTO> payments = paymentService.getPaymentByPurchaser(principal.getUsername());
        return ResponseEntity.ok(payments);
    }

    @Operation(summary = "전체 결제 내역 조회", description = "모든 결제 내역을 조회합니다. 환불한 결제(REFUNDED)와 환불이 필요한 결제(REFUND_REQUIRED)도 status로 구분해 포함합니다.")
    @ApiResponses(value = {
            @ApiResponse(
                    responseCode = "200",
                    description = "결제 내역 조회 성공 (결제 내역이 없어도 빈 배열 반환)",
                    content = @Content(mediaType = "application/json", schema = @Schema(type = "array", implementation = PaymentDTO.class))
            ),
            @ApiResponse(
                    responseCode = "500",
                    description = "서버 내부 오류",
                    content = @Content
            )
    })
    @GetMapping("/all")
    public ResponseEntity<List<PaymentDTO>> getAllPayments() {
        List<PaymentDTO> payments = paymentService.getAllPayments();
        return ResponseEntity.ok(payments);
    }

    @Operation(summary = "결제 내역 삭제", description = "특정 결제 내역을 삭제합니다.\n\n아임포트와 연동된 실제 결제 취소는 동작하지 않습니다. "
            + "결제된 주문의 기록을 지운 뒤 같은 결제 UID로 결제 확인을 다시 요청하면 이중 결제로 보아 환불하므로 주의합니다.")
    @ApiResponses(value = {
            @ApiResponse(
                    responseCode = "200",
                    description = "결제 내역 삭제 성공",
                    content = @Content(mediaType = "application/json", schema = @Schema(type = "boolean", example = "true"))
            ),
            @ApiResponse(
                    responseCode = "500",
                    description = "서버 내부 오류",
                    content = @Content
            )
    })
    @DeleteMapping("/{paymentId}")
    public ResponseEntity<Boolean> deletePayment(@Parameter(description = "삭제할 결제 ID", required = true, example = "PAY_20241217143055ABC123")
                                                     @PathVariable("paymentId") String paymentId) {
        Boolean result = paymentService.deletePayment(paymentId);
        return ResponseEntity.ok(result);
    }
}