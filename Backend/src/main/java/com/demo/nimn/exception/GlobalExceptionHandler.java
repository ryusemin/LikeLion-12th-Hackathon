package com.demo.nimn.exception;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.TypeMismatchException;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestCookieException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    // 🔥 우리가 만든 에러 처리
    @ExceptionHandler(CustomException.class)
    public ResponseEntity<ErrorResponse> handleCustomException(CustomException e) {
        return respond(e.getErrorCode());
    }

    // 📥 요청이 잘못된 경우(#47): 파라미터·본문을 읽지 못했거나 형식·검증에 맞지 않는다.
    // 서버 장애가 아니므로 500이 아니라 400으로 답하고 ERROR 로그로 남기지 않는다.
    @ExceptionHandler({
            MissingServletRequestParameterException.class,
            MissingServletRequestPartException.class,
            MissingRequestHeaderException.class,
            MissingRequestCookieException.class,
            TypeMismatchException.class,
            HttpMessageNotReadableException.class,
            MethodArgumentNotValidException.class,
            HandlerMethodValidationException.class
    })
    public ResponseEntity<ErrorResponse> handleBadRequest(Exception e, HttpServletRequest request) {
        logClientError(e, request);
        return respond(ErrorCode.INVALID_INPUT);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ErrorResponse> handleMethodNotSupported(HttpRequestMethodNotSupportedException e,
                                                                  HttpServletRequest request) {
        logClientError(e, request);
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(ErrorCode.METHOD_NOT_ALLOWED.getStatus());
        if (e.getSupportedHttpMethods() != null) {
            builder.allow(e.getSupportedHttpMethods().toArray(HttpMethod[]::new));
        }
        return builder.contentType(MediaType.APPLICATION_JSON).body(body(ErrorCode.METHOD_NOT_ALLOWED));
    }

    // Accept에 맞는 응답 형식이 없다(#51). 응답 본문은 아래 respond()처럼 JSON으로 고정해 보낸다.
    @ExceptionHandler(HttpMediaTypeNotAcceptableException.class)
    public ResponseEntity<ErrorResponse> handleNotAcceptable(HttpMediaTypeNotAcceptableException e,
                                                             HttpServletRequest request) {
        logClientError(e, request);
        return respond(ErrorCode.NOT_ACCEPTABLE);
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ErrorResponse> handleMediaTypeNotSupported(HttpMediaTypeNotSupportedException e,
                                                                     HttpServletRequest request) {
        logClientError(e, request);
        return respond(ErrorCode.UNSUPPORTED_MEDIA_TYPE);
    }

    // 업로드 크기 제한 초과(#49). 컨트롤러에 닿기 전, 멀티파트를 읽을 때 난다.
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ErrorResponse> handleUploadTooLarge(MaxUploadSizeExceededException e, HttpServletRequest request) {
        logClientError(e, request);
        return respond(ErrorCode.PAYLOAD_TOO_LARGE);
    }

    // 없는 경로. 비로그인 요청은 Security 인가에서 먼저 401로 끝나므로 여기에는 로그인한 요청만 온다.
    @ExceptionHandler({NoResourceFoundException.class, NoHandlerFoundException.class})
    public ResponseEntity<ErrorResponse> handleNotFound(Exception e, HttpServletRequest request) {
        logClientError(e, request);
        return respond(ErrorCode.RESOURCE_NOT_FOUND);
    }

    // 💥 예상 못한 에러
    // 응답에는 내부 정보를 숨기고, 원인을 찾을 수 있게 서버 로그에 예외와 스택을 남긴다(#39).
    // 쿼리 문자열·요청 본문·헤더에는 토큰이나 인증번호가 들어올 수 있어 메서드와 경로만 남긴다.
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleException(Exception e, HttpServletRequest request) {

        log.error("처리되지 않은 예외: {} {}", request.getMethod(), request.getRequestURI(), e);

        return ResponseEntity
                .status(ErrorCode.INTERNAL_SERVER_ERROR.getStatus())
                .contentType(MediaType.APPLICATION_JSON)
                .body(ErrorResponse.builder()
                        .status(500)
                        .message("서버 내부 오류")
                        .code("INTERNAL_SERVER_ERROR")
                        .build());
    }

    // 클라이언트 오류는 예외 종류만 WARN 한 줄로 남긴다.
    // 예외 메시지에는 요청 본문 일부(JSON 파싱 오류)나 파라미터 값이 들어갈 수 있어 남기지 않는다.
    private void logClientError(Exception e, HttpServletRequest request) {
        log.warn("잘못된 요청: {} {} ({})", request.getMethod(), request.getRequestURI(), e.getClass().getSimpleName());
    }

    // 오류 응답은 Content-Type을 JSON으로 고정한다. 정하지 않으면 요청의 Accept(예: <img>의 image/*)나
    // 핸들러의 produces와 맞춰 보려다 실패해, 본문 없는 응답이나 Servlet 예외로 바뀐다(#51).
    private static ResponseEntity<ErrorResponse> respond(ErrorCode errorCode) {
        return ResponseEntity.status(errorCode.getStatus()).contentType(MediaType.APPLICATION_JSON).body(body(errorCode));
    }

    private static ErrorResponse body(ErrorCode errorCode) {
        return ErrorResponse.builder()
                .status(errorCode.getStatus().value())
                .message(errorCode.getMessage())
                .code(errorCode.name())
                .build();
    }
}
