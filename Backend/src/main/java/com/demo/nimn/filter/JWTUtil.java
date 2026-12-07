package com.demo.nimn.filter;


import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.security.Key;
import java.util.Date;

/**
 * JWT 발급과 검증 (#13).
 * Access·Refresh 토큰은 같은 키로 서명하므로 category 클레임으로 용도를 구분하고,
 * 검증은 {@link #parse}로 한 번만 파싱해 서명·만료·용도를 함께 확인한다.
 */
@Component
public class JWTUtil {

    private static final String EMAIL = "email";
    private static final String ROLE = "role";
    private static final String CATEGORY = "category";
    private static final long ACCESS_EXPIRES_MS = 60 * 60 * 1000L; // 1시간
    private static final long REFRESH_EXPIRES_MS = 7 * 24 * 60 * 60 * 1000L; // 7일

    private final Key key;

    public JWTUtil(@Value("${spring.jwt.secret}") String secret) {
        byte[] byteSecretKey = Decoders.BASE64.decode(secret);
        key = Keys.hmacShaKeyFor(byteSecretKey);
    }

    public enum TokenCategory {
        ACCESS("access"), REFRESH("refresh");

        private final String claim;

        TokenCategory(String claim) {
            this.claim = claim;
        }
    }

    /** 검증을 통과한 토큰의 내용. Refresh 토큰의 role은 null이다. */
    public record TokenClaims(String email, String role) {
    }

    /** 토큰을 쓸 수 없을 때 던진다. 만료 여부만 구분하고, 원인·토큰 원문은 담지 않는다. */
    public static final class InvalidTokenException extends RuntimeException {
        private final boolean expired;

        public InvalidTokenException(boolean expired) {
            super(expired ? "expired token" : "invalid token", null, false, false);
            this.expired = expired;
        }

        public boolean isExpired() {
            return expired;
        }
    }

    /**
     * 서명·만료·용도를 한 번의 파싱으로 확인한다.
     * 용도가 다르거나(category 없음 포함) 형식·서명이 틀리면 invalid, 용도는 맞는데 만료됐으면 expired로 던진다.
     */
    public TokenClaims parse(String token, TokenCategory expected) {
        try {
            Claims claims = Jwts.parserBuilder().setSigningKey(key).build().parseClaimsJws(token).getBody();
            String email = claims.get(EMAIL, String.class);
            String role = claims.get(ROLE, String.class);
            if (!expected.claim.equals(claims.get(CATEGORY, String.class))
                    || email == null || email.isBlank()
                    || (expected == TokenCategory.ACCESS && (role == null || role.isBlank()))) {
                throw new InvalidTokenException(false);
            }
            return new TokenClaims(email, role);
        } catch (ExpiredJwtException e) {
            // jjwt는 서명을 먼저 검증하므로 여기 claims는 우리 키로 서명된 값이다.
            // 다른 용도(또는 용도 없음)의 토큰이면 만료가 아니라 잘못된 토큰으로 본다.
            throw new InvalidTokenException(expected.claim.equals(String.valueOf(e.getClaims().get(CATEGORY))));
        } catch (InvalidTokenException e) {
            throw e;
        } catch (RuntimeException e) {
            // 형식·서명 오류, 클레임 타입 불일치 등은 모두 잘못된 토큰이다. 원인·토큰 원문은 남기지 않는다.
            throw new InvalidTokenException(false);
        }
    }

    public String createAccessJwt(String email, String role) {
        Claims claims = Jwts.claims();
        claims.put(EMAIL, email);
        claims.put(ROLE, role);
        claims.put(CATEGORY, TokenCategory.ACCESS.claim);
        return sign(claims, ACCESS_EXPIRES_MS);
    }

    public String createRefreshJwt(String email) {
        Claims claims = Jwts.claims();
        claims.put(EMAIL, email);
        claims.put(CATEGORY, TokenCategory.REFRESH.claim);
        return sign(claims, REFRESH_EXPIRES_MS);
    }

    private String sign(Claims claims, long expiresMs) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .setClaims(claims)
                .setIssuedAt(new Date(now))
                .setExpiration(new Date(now + expiresMs))
                .signWith(key, SignatureAlgorithm.HS256)
                .compact();
    }
}
