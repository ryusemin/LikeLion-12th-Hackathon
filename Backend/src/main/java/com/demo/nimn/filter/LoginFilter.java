package com.demo.nimn.filter;

import com.demo.nimn.config.security.RefreshTokenCookie;
import com.demo.nimn.dto.auth.CustomUserDetails;
import com.demo.nimn.dto.auth.UserDTO;
import com.demo.nimn.service.auth.AuthService;
import com.demo.nimn.service.auth.RefreshTokenService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import java.io.IOException;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

public class LoginFilter extends UsernamePasswordAuthenticationFilter {

    private final RefreshTokenCookie refreshTokenCookie;
    private final AuthenticationManager authenticationManager;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final AuthService authService;

    public LoginFilter(AuthenticationManager authenticationManager, RefreshTokenCookie refreshTokenCookie,
                       String customLoginUrl, AuthService authService) {
        this.authenticationManager = authenticationManager;
        this.authService = authService;
        this.refreshTokenCookie = refreshTokenCookie;
        setFilterProcessesUrl(customLoginUrl); // 커스텀 URL 경로 설정
    }

    @Override
    public Authentication attemptAuthentication(HttpServletRequest request, HttpServletResponse response) throws AuthenticationException {
        // 필터는 모든 요청이 공유하는 하나의 객체이므로 요청 본문은 지역 변수로만 다룬다 (#9).
        UserDTO loginRequest;
        try {
            loginRequest = objectMapper.readValue(request.getInputStream(), UserDTO.class);
        } catch (IOException e) {
            logger.error("Error parsing login request: ", e);
            throw new RuntimeException(e);
        }

        //스프링 시큐리티에서 email과 password를 검증하기 위해서는 token에 담아야 함
        UsernamePasswordAuthenticationToken authToken =
                UsernamePasswordAuthenticationToken.unauthenticated(loginRequest.getEmail(), loginRequest.getPassword());

        //token에 담은 검증을 위한 AuthenticationManager로 전달
        return authenticationManager.authenticate(authToken);
    }

    //로그인 성공시 실행하는 메소드 (여기서 JWT를 발급하면 됨)
    @Override
    protected void successfulAuthentication(HttpServletRequest request, HttpServletResponse response, FilterChain chain, Authentication authentication) {
        try {
            //UserDetailsS
            CustomUserDetails customUserDetails = (CustomUserDetails) authentication.getPrincipal();

            String email = customUserDetails.getUsername();

            Collection<? extends GrantedAuthority> authorities = authentication.getAuthorities();
            Iterator<? extends GrantedAuthority> iterator = authorities.iterator();
            GrantedAuthority auth = iterator.next();

            String role = auth.getAuthority();

            Map<String, Object> tokens = authService.loginSuccess(email, role);

            String accessToken = (String) tokens.get("accessToken");
            String refreshToken = (String) tokens.get("refreshToken");

            Map<String, Object> body = new HashMap<>();
            body.put("accessToken", accessToken);
            body.put("isSuccess", "성공");

            // Refresh Token은 HttpOnly 쿠키로만 전달한다. 속성은 재발급·로그아웃과 같다 (#13).
            refreshTokenCookie.issue(response, refreshToken);

            response.setContentType("application/json");
            response.setCharacterEncoding("UTF-8");

            String jsonResponse = objectMapper.writeValueAsString(body);

            if (!response.isCommitted()) { // 이미 flush 됐는지 확인
                response.getWriter().write(jsonResponse);
                response.getWriter().flush();
            }

        } catch (IOException e) {
            e.printStackTrace();
            // 이미 commit 되었으면 추가 응답 불가
            if (!response.isCommitted()) {
                try {
                    response.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
                    response.getWriter().write("{\"error\": \"Internal server error\"}");
                    response.getWriter().flush();
                } catch (IOException ioException) {
                    ioException.printStackTrace(); // 로그만 남김
                }
            }
        }
    }

    //로그인 실패시 실행하는 메소드
    @Override
    protected void unsuccessfulAuthentication(HttpServletRequest request, HttpServletResponse response, AuthenticationException failed) throws IOException {
        //로그인 실패시 401 응답 코드 반환
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED); // 401
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");

        String jsonResponse = "{\"isSuccess\": \"실패\", \"message\": \"" + failed.getMessage() + "\"}";

        response.getWriter().write(jsonResponse);
        response.getWriter().flush();
        logger.info("로그인 실패");
    }
}
