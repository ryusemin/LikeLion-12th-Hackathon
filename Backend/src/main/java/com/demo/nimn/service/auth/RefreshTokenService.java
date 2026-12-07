package com.demo.nimn.service.auth;

/**
 * Refresh Token 세션 저장소 (#11).
 * 로그인마다 세션(sid)을 따로 만들고(여러 기기 허용), 세션마다 현재 Refresh Token의 고유 ID(jti)만 저장한다.
 * 교체·로그아웃은 저장된 jti와 비교해 원자적으로 처리한다.
 */
public interface RefreshTokenService {

    /** 재발급 시 비교·교체 결과. */
    enum RotationResult {
        /** 현재 토큰이 맞아 새 jti로 교체했다. */
        ROTATED,
        /** 방금(유예 시간 안) 교체된 직전 토큰이다. 동시 요청으로 보고 세션은 그대로 둔다. */
        ALREADY_ROTATED,
        /** 유예 시간이 지난 예전 토큰이다. 탈취·재사용으로 보고 이 세션을 끊었다. */
        REUSED,
        /** 세션이 없다(로그아웃·만료·전체 무효화). */
        MISSING
    }

    void createSession(String email, String sid, String jti);

    RotationResult rotate(String email, String sid, String presentedJti, String newJti);

    /** 현재 jti 또는 유예 안의 직전 jti가 일치할 때 그 세션을 지운다. 다른 기기 세션은 남는다. */
    void revokeSession(String email, String sid, String jti);

    /** 회원의 모든 세션을 지운다(비밀번호 재설정 등). */
    void revokeAllSessions(String email);
}
