package com.demo.nimn.exception;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    // 🔥 우리가 만든 에러 처리
    @ExceptionHandler(CustomException.class)
    public ResponseEntity<ErrorResponse> handleCustomException(CustomException e) {

        ErrorCode errorCode = e.getErrorCode();

        return ResponseEntity
                .status(errorCode.getStatus())
                .body(ErrorResponse.builder()
                        .status(errorCode.getStatus().value())
                        .message(errorCode.getMessage())
                        .code(errorCode.name())
                        .build());
    }

    // 💥 예상 못한 에러
    // 응답에는 내부 정보를 숨기고, 원인을 찾을 수 있게 서버 로그에 예외와 스택을 남긴다(#39).
    // 쿼리 문자열·요청 본문·헤더에는 토큰이나 인증번호가 들어올 수 있어 메서드와 경로만 남긴다.
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleException(Exception e, HttpServletRequest request) {

        log.error("처리되지 않은 예외: {} {}", request.getMethod(), request.getRequestURI(), e);

        return ResponseEntity
                .status(ErrorCode.INTERNAL_SERVER_ERROR.getStatus())
                .body(ErrorResponse.builder()
                        .status(500)
                        .message("서버 내부 오류")
                        .code("INTERNAL_SERVER_ERROR")
                        .build());
    }
}
