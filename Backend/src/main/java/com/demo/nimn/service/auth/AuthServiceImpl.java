package com.demo.nimn.service.auth;

import com.demo.nimn.dto.auth.TokenResponse;
import com.demo.nimn.entity.auth.Users;
import com.demo.nimn.exception.CustomException;
import com.demo.nimn.exception.ErrorCode;
import com.demo.nimn.filter.JWTUtil;
import com.demo.nimn.repository.auth.UserRepository;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.Map;

@Service
public class AuthServiceImpl implements AuthService{

    private final JWTUtil jwtUtil;
    private final RefreshTokenService refreshTokenService;
    private final UserRepository userRepository;

    public AuthServiceImpl(JWTUtil jwtUtil, RefreshTokenService refreshTokenService, UserRepository userRepository) {
        this.jwtUtil = jwtUtil;
        this.refreshTokenService = refreshTokenService;
        this.userRepository = userRepository;
    }

    @Override
    public TokenResponse reissueAccessToken(String refreshToken) {

        if (refreshToken == null) {
            throw new CustomException(ErrorCode.REFRESH_TOKEN_NOT_FOUND);
        }

        // 1. 서명·만료·용도 확인 (#13). 형식이 깨졌거나 Access Token이면 Redis를 건드리지 않고 401로 답한다.
        String email;
        try {
            email = jwtUtil.parse(refreshToken, JWTUtil.TokenCategory.REFRESH).email();
        } catch (JWTUtil.InvalidTokenException e) {
            throw new CustomException(ErrorCode.INVALID_REFRESH_TOKEN);
        }

        // 3. Redis에 저장된 값 조회
        String savedToken = refreshTokenService.getRefreshToken(email);

        // 🔥 4. 재사용 / 변조 감지
        if (savedToken == null) {
            throw new CustomException(ErrorCode.INVALID_REFRESH_TOKEN);
        }

        if (!savedToken.equals(refreshToken)) {
            // 🔥 재사용 공격 감지 (중요)
            refreshTokenService.deleteRefreshToken(email); // 전체 세션 종료 느낌
            throw new CustomException(ErrorCode.INVALID_REFRESH_TOKEN);
        }

        // 5. 유저 조회
        Users user = userRepository.findByEmail(email);
        if (user == null) {
            throw new CustomException(ErrorCode.USER_NOT_FOUND);
        }

        // 🔥 6. 기존 refresh 삭제 (Rotation 핵심)
        refreshTokenService.deleteRefreshToken(email);

        // 🔥 7. 새 토큰 발급
        String newAccessToken = jwtUtil.createAccessJwt(email, user.getRole());
        String newRefreshToken = jwtUtil.createRefreshJwt(email);

        // 🔥 8. Redis 저장
        refreshTokenService.saveRefreshToken(email, newRefreshToken);

        // 9. 응답 객체 반환
        return new TokenResponse(newAccessToken, newRefreshToken);
    }

    @Override
    public void userLogout(String refreshToken) {

        if (refreshToken == null) {
            throw new CustomException(ErrorCode.REFRESH_TOKEN_NOT_FOUND);
        }

        // 쿠키 삭제는 컨트롤러가 항상 한다. 여기서는 유효한 Refresh Token일 때만 그 세션을 지운다.
        String email;
        try {
            email = jwtUtil.parse(refreshToken, JWTUtil.TokenCategory.REFRESH).email();
        } catch (JWTUtil.InvalidTokenException e) {
            // 깨졌거나 만료됐거나 다른 용도의 토큰이면 지울 세션이 없다(만료된 세션은 Redis TTL로 사라진다).
            return;
        }

        // Redis 삭제
        refreshTokenService.deleteRefreshToken(email);
    }

    @Override
    public Map<String, Object> loginSuccess(String email, String role) {

        String accessToken = jwtUtil.createAccessJwt(email, role);
        String refreshToken = jwtUtil.createRefreshJwt(email);

        refreshTokenService.saveRefreshToken(email, refreshToken);

        Map<String, Object> result = new HashMap<>();
        result.put("accessToken", accessToken);
        result.put("refreshToken", refreshToken);

        return result;
    }
}
