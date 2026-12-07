package com.demo.nimn.controller.auth;

import com.demo.nimn.config.security.RefreshTokenCookie;
import com.demo.nimn.dto.auth.TokenResponse;
import com.demo.nimn.dto.auth.UserDTO;
import com.demo.nimn.service.auth.AuthService;
import com.demo.nimn.service.auth.UserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;


@Tag(name="인증 API", description = "유저 인증 관리")
@RestController
@RequestMapping("/auth")
public class AuthController {

    private final AuthService authService;
    private final RefreshTokenCookie refreshTokenCookie;

    public AuthController(AuthService authService, RefreshTokenCookie refreshTokenCookie) {
        this.authService = authService;
        this.refreshTokenCookie = refreshTokenCookie;
    }

    @Operation(summary = "로그인", description = "로그인에 성공하면 응답 Header에 jwt를 포함")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "성공"),
            @ApiResponse(responseCode = "401", description = "인증 실패", content = @Content()),
            @ApiResponse(responseCode = "403", description = "로그인 실패", content = @Content()),
            @ApiResponse(responseCode = "500", description = "서버 오류", content = @Content())
    })
    @PostMapping("/login")
    public void login (@RequestBody UserDTO userDTO) {
    }

    @Operation(summary = "로그아웃", description = "로그아웃을 진행, 쿠키에 담긴 jwt 토큰을 삭제합니다.", security = @SecurityRequirement(name = "accessToken"))
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "로그아웃 성공"),
            @ApiResponse(responseCode = "401", description = "인증 실패", content = @Content()),
            @ApiResponse(responseCode = "500", description = "서버 오류", content = @Content())
    })
    @PostMapping("/logout")
    public ResponseEntity<?> logout(HttpServletRequest request,
                                    HttpServletResponse response) {

        String refreshToken = extractRefreshToken(request);

        authService.userLogout(refreshToken);

        // 발급할 때와 같은 속성으로 쿠키를 지운다 (#13).
        refreshTokenCookie.clear(response);

        return ResponseEntity.ok().build();
    }

    @Operation(summary = "엑세스 토큰 재발급", description = "쿠키의 리프레시 토큰으로 엑세스 토큰을 재발급하고 리프레시 토큰을 교체한다. "
            + "로그인마다 별도 세션이며, 같은 세션의 동시 재발급은 하나만 교체된다 (#11).")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "성공. 새 리프레시 토큰은 쿠키로 교체된다."),
            @ApiResponse(responseCode = "401", description = "REFRESH_TOKEN_ROTATED: 다른 요청이 방금 교체함(세션 유지, 최신 쿠키로 다시 요청). "
                    + "INVALID_REFRESH_TOKEN: 만료·위조·재사용·세션 없음(다시 로그인). REFRESH_TOKEN_NOT_FOUND: 쿠키 없음.", content = @Content()),
            @ApiResponse(responseCode = "403", description = "로그인 실패", content = @Content()),
            @ApiResponse(responseCode = "500", description = "서버 오류", content = @Content())
    })
    @PostMapping("/refresh")
    public ResponseEntity<?> refresh(HttpServletRequest request, HttpServletResponse response) {

        String refreshToken = extractRefreshToken(request);

        TokenResponse tokenResponse = authService.reissueAccessToken(refreshToken);

        // 교체된 Refresh Token으로 쿠키를 갱신한다. 속성은 로그인·로그아웃과 같다 (#13).
        refreshTokenCookie.issue(response, tokenResponse.getRefreshToken());

        Map<String, Object> body = new HashMap<>();
        body.put("accessToken", tokenResponse.getAccessToken());
        body.put("isSuccess", "성공");

        return ResponseEntity.ok(body);
    }

    private String extractRefreshToken(HttpServletRequest request) {
        if (request.getCookies() == null) return null;

        for (Cookie cookie : request.getCookies()) {
            if (RefreshTokenCookie.NAME.equals(cookie.getName())) {
                return cookie.getValue();
            }
        }
        return null;
    }
}
