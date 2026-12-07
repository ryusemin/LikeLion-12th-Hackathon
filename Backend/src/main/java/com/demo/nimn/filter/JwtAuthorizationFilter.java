package com.demo.nimn.filter;

import com.demo.nimn.dto.auth.CustomUserDetails;
import com.demo.nimn.entity.auth.Users;
import com.demo.nimn.exception.ErrorCode;
import com.demo.nimn.exception.ErrorResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

public class JwtAuthorizationFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";

    private final JWTUtil jwtUtil;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public JwtAuthorizationFilter(JWTUtil jwtUtil) {
        this.jwtUtil = jwtUtil;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain) throws ServletException, IOException {
        // 공개 여부는 ApiAccessRules가 정한다. 이 필터는 Authorization 헤더가 있을 때만 Access Token을 검증한다 (#13).
        // 공개 API라도 만료·잘못된 Bearer 헤더를 붙이면 401이다(프론트 apiFetch는 재발급 후 비로그인으로 다시 보낸다).
        String authorization = request.getHeader("Authorization");
        if (authorization == null || !authorization.startsWith(BEARER_PREFIX)) {
            filterChain.doFilter(request, response);
            return;
        }

        // 프론트는 401을 보고 Refresh Token으로 재발급하므로, 토큰 문제는 500이 아니라 401로 응답한다 (#4).
        // 서명·만료·용도를 한 번에 확인하며 Refresh Token은 받지 않는다. 토큰 원문은 로그·응답에 남기지 않는다.
        JWTUtil.TokenClaims claims;
        try {
            claims = jwtUtil.parse(authorization.substring(BEARER_PREFIX.length()), JWTUtil.TokenCategory.ACCESS);
        } catch (JWTUtil.InvalidTokenException e) {
            writeUnauthorized(response, e.isExpired() ? ErrorCode.ACCESS_TOKEN_EXPIRED : ErrorCode.INVALID_ACCESS_TOKEN);
            return;
        }

        Users userEntity = Users.builder()
                .email(claims.email())
                .role(claims.role())
                .build();
        CustomUserDetails customUserDetails = new CustomUserDetails(userEntity);
        Authentication authToken = new UsernamePasswordAuthenticationToken(customUserDetails, null, customUserDetails.getAuthorities());
        SecurityContextHolder.getContext().setAuthentication(authToken);

        filterChain.doFilter(request, response);
    }

    private void writeUnauthorized(HttpServletResponse response, ErrorCode errorCode) throws IOException {
        response.setStatus(errorCode.getStatus().value());
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        objectMapper.writeValue(response.getWriter(), ErrorResponse.builder()
                .status(errorCode.getStatus().value())
                .message(errorCode.getMessage())
                .code(errorCode.name())
                .build());
    }
}
