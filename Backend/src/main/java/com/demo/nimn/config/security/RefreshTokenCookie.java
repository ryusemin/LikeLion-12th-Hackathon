package com.demo.nimn.config.security;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Refresh Token 쿠키의 발급·삭제를 한 곳에서 같은 속성으로 만든다 (#13).
 * 운영은 프론트와 API가 같은 사이트(https://nimn.store)라 SameSite=Strict로도 새로고침 복원·재발급이 동작하고,
 * 다른 사이트에서 보낸 요청에는 쿠키가 실리지 않아 재발급·로그아웃의 CSRF를 막는다.
 * Secure는 HTTPS인 운영에서 켜고, HTTP인 로컬(dev)에서만 nimn.auth.cookie.secure=false로 끈다.
 */
@Component
public class RefreshTokenCookie {

    public static final String NAME = "refreshToken";
    private static final Duration MAX_AGE = Duration.ofDays(7);

    private final boolean secure;

    public RefreshTokenCookie(@Value("${nimn.auth.cookie.secure:true}") boolean secure) {
        this.secure = secure;
    }

    public void issue(HttpServletResponse response, String refreshToken) {
        add(response, refreshToken, MAX_AGE);
    }

    /** 발급할 때와 같은 이름·Path·속성으로 만료시켜야 브라우저가 같은 쿠키로 보고 지운다. */
    public void clear(HttpServletResponse response) {
        add(response, "", Duration.ZERO);
    }

    private void add(HttpServletResponse response, String value, Duration maxAge) {
        ResponseCookie cookie = ResponseCookie.from(NAME, value)
                .httpOnly(true)
                .secure(secure)
                .sameSite("Strict")
                .path("/")
                .maxAge(maxAge)
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }
}
