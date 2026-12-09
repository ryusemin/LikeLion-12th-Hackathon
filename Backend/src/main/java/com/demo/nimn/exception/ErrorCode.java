package com.demo.nimn.exception;

import org.springframework.http.HttpStatus;

public enum ErrorCode {

    // 🔐 Auth 관련
    REFRESH_TOKEN_NOT_FOUND(HttpStatus.UNAUTHORIZED, "Refresh token 없음"),
    INVALID_REFRESH_TOKEN(HttpStatus.UNAUTHORIZED, "유효하지 않은 refresh token"),
    // 다른 탭·요청이 방금 같은 Refresh Token으로 재발급했다. 세션은 유지되며 최신 쿠키로 다시 요청하면 된다 (#11).
    REFRESH_TOKEN_ROTATED(HttpStatus.UNAUTHORIZED, "다른 요청이 먼저 재발급했습니다. 다시 시도해주세요."),
    ACCESS_TOKEN_EXPIRED(HttpStatus.UNAUTHORIZED, "Access token 만료"),
    INVALID_ACCESS_TOKEN(HttpStatus.UNAUTHORIZED, "유효하지 않은 access token"),
    AUTHENTICATION_REQUIRED(HttpStatus.UNAUTHORIZED, "로그인이 필요합니다."),
    ACCESS_DENIED(HttpStatus.FORBIDDEN, "접근 권한이 없습니다."),

    // 👤 User 관련
    USER_NOT_FOUND(HttpStatus.NOT_FOUND, "사용자를 찾을 수 없습니다"),
    DUPLICATE_EMAIL(HttpStatus.BAD_REQUEST, "이미 존재하는 이메일"),

    // ✉️ 이메일 인증 관련
    EMAIL_VERIFICATION_CODE_NOT_FOUND(HttpStatus.BAD_REQUEST, "인증번호가 없거나 만료되었습니다. 다시 요청해주세요."),
    EMAIL_VERIFICATION_CODE_MISMATCH(HttpStatus.UNAUTHORIZED, "인증번호가 일치하지 않습니다."),
    EMAIL_VERIFICATION_TOO_MANY_REQUESTS(HttpStatus.TOO_MANY_REQUESTS, "요청이 너무 많습니다. 잠시 후 다시 시도해주세요."),
    EMAIL_VERIFICATION_REQUIRED(HttpStatus.FORBIDDEN, "이메일 인증이 필요합니다."),

    // 📥 요청
    INVALID_INPUT(HttpStatus.BAD_REQUEST, "잘못된 요청입니다."),
    // 남의 데이터도 없는 데이터와 같은 응답으로 답해 존재 여부를 드러내지 않는다 (#8).
    RESOURCE_NOT_FOUND(HttpStatus.NOT_FOUND, "요청한 데이터를 찾을 수 없습니다."),
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "지원하지 않는 요청 방식입니다."),
    UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "지원하지 않는 요청 형식입니다."),
    // 요청의 Accept에 맞는 응답 형식이 없다 (#51).
    NOT_ACCEPTABLE(HttpStatus.NOT_ACCEPTABLE, "지원하지 않는 응답 형식입니다."),
    // 업로드 크기 제한(spring.servlet.multipart.*)을 넘었다 (#49).
    PAYLOAD_TOO_LARGE(HttpStatus.PAYLOAD_TOO_LARGE, "파일이 너무 큽니다. 이미지는 10MB 이하로 올려주세요."),

    // 💳 결제 (#12)
    // PG에 없는 결제이거나 다른 주문의 결제다. 남의 결제일 수 있어 환불하지 않는다.
    PAYMENT_VERIFICATION_FAILED(HttpStatus.BAD_REQUEST, "결제 정보를 확인할 수 없습니다."),
    PAYMENT_NOT_COMPLETED(HttpStatus.BAD_REQUEST, "결제가 완료되지 않았습니다."),
    // 금액·통화가 주문과 다르거나 이미 결제·취소된 주문이라 이번 결제를 환불했다.
    PAYMENT_REFUNDED(HttpStatus.CONFLICT, "주문에 반영할 수 없는 결제라 결제를 취소했습니다."),
    // 환불해야 하는 결제인데 PG 환불이 실패했다. 결제 기록에 REFUND_REQUIRED로 남는다.
    PAYMENT_REFUND_REQUIRED(HttpStatus.BAD_GATEWAY, "결제 취소가 처리되지 않았습니다. 고객센터로 문의해주세요."),
    // PG 확인(또는 환불)은 끝났지만 DB 기록이 실패했다. 로그에 수동 대조용 정보를 남긴다. 결제 확인은 같은 요청으로 다시 시도하면 반영된다.
    PAYMENT_RECORD_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "결제 결과를 저장하지 못했습니다. 새로 결제하지 말고 다시 확인하거나 고객센터로 문의해주세요."),
    // PG 조회가 실패했다. 주문은 그대로이며 같은 요청으로 다시 시도할 수 있다.
    PAYMENT_GATEWAY_ERROR(HttpStatus.BAD_GATEWAY, "결제 확인이 지연되고 있습니다. 잠시 후 다시 시도해주세요."),

    // 💥 서버
    INTERNAL_SERVER_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "서버 에러");

    private final HttpStatus status;
    private final String message;

    ErrorCode(HttpStatus status, String message) {
        this.status = status;
        this.message = message;
    }

    public HttpStatus getStatus() { return status; }
    public String getMessage() { return message; }
}
