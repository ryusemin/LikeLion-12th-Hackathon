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
import java.util.UUID;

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

        // 1. 서명·만료·용도·세션 ID 확인 (#13, #11). 형식이 깨졌거나 Access Token이면 Redis를 건드리지 않는다.
        JWTUtil.TokenClaims claims;
        try {
            claims = jwtUtil.parse(refreshToken, JWTUtil.TokenCategory.REFRESH);
        } catch (JWTUtil.InvalidTokenException e) {
            throw new CustomException(ErrorCode.INVALID_REFRESH_TOKEN);
        }
        String email = claims.email();

        // 2. 역할은 토큰이 아니라 현재 DB 값으로 발급한다.
        Users user = userRepository.findByEmail(email);
        if (user == null) {
            throw new CustomException(ErrorCode.USER_NOT_FOUND);
        }

        // 3. 세션의 현재 jti와 비교해 새 jti로 원자적으로 교체한다 (#11).
        String newJti = UUID.randomUUID().toString();
        switch (refreshTokenService.rotate(email, claims.sid(), claims.jti(), newJti)) {
            case ROTATED -> {
                return new TokenResponse(
                        jwtUtil.createAccessJwt(email, user.getRole()),
                        jwtUtil.createRefreshJwt(email, claims.sid(), newJti));
            }
            // 다른 탭·요청이 방금 교체했다. 세션은 유지하고, 클라이언트는 최신 쿠키로 다시 요청한다.
            case ALREADY_ROTATED -> throw new CustomException(ErrorCode.REFRESH_TOKEN_ROTATED);
            // 유예 시간이 지난 예전 토큰(재사용)은 이 세션을 끊었고, 세션이 없으면 다시 로그인해야 한다.
            default -> throw new CustomException(ErrorCode.INVALID_REFRESH_TOKEN);
        }
    }

    @Override
    public void userLogout(String refreshToken) {

        if (refreshToken == null) {
            throw new CustomException(ErrorCode.REFRESH_TOKEN_NOT_FOUND);
        }

        // 쿠키 삭제는 컨트롤러가 항상 한다. 여기서는 세션의 현재 토큰일 때만 그 세션을 지운다(다른 기기 세션은 남는다).
        JWTUtil.TokenClaims claims;
        try {
            claims = jwtUtil.parse(refreshToken, JWTUtil.TokenCategory.REFRESH);
        } catch (JWTUtil.InvalidTokenException e) {
            // 깨졌거나 만료됐거나 다른 용도의 토큰이면 지울 세션이 없다(만료된 세션은 Redis TTL로 사라진다).
            return;
        }
        refreshTokenService.revokeSession(claims.email(), claims.sid(), claims.jti());
    }

    @Override
    public Map<String, Object> loginSuccess(String email, String role) {

        // 로그인마다 새 세션을 만든다. 같은 계정의 다른 기기 세션은 그대로 둔다 (#11).
        String sid = UUID.randomUUID().toString();
        String jti = UUID.randomUUID().toString();
        String accessToken = jwtUtil.createAccessJwt(email, role);
        String refreshToken = jwtUtil.createRefreshJwt(email, sid, jti);

        refreshTokenService.createSession(email, sid, jti);

        Map<String, Object> result = new HashMap<>();
        result.put("accessToken", accessToken);
        result.put("refreshToken", refreshToken);

        return result;
    }
}
