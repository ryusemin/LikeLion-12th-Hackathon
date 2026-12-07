package com.demo.nimn.service.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;

/**
 * Redis 키 (#11)
 * - refresh:{email}:{sid}      현재 Refresh Token의 jti (TTL 7일)
 * - refresh-prev:{email}:{sid} 방금 교체된 직전 jti (TTL 유예 시간)
 * - refresh-sessions:{email}   회원의 세션 ID 목록 (전체 무효화용)
 * 비교와 교체·삭제는 Lua 스크립트 하나로 실행해 동시 요청 사이에 끼어들 틈이 없다.
 * 한계: 유예는 바로 직전 한 세대만 기억한다(유예 안에 두 번 교체된 뒤 도착한 더 오래된 토큰은 재사용으로 본다).
 * 자연 만료된 세션 ID는 세션 목록에서 바로 빠지지 않고, 목록의 TTL이 지나야 사라진다.
 */
@Service
public class RefreshTokenServiceImpl implements RefreshTokenService {

    private static final Duration SESSION_TTL = Duration.ofDays(7);

    private static final RedisScript<Long> CREATE = new DefaultRedisScript<>("""
            redis.call('SET', KEYS[1], ARGV[1], 'EX', ARGV[2])
            redis.call('SADD', KEYS[2], ARGV[3])
            redis.call('EXPIRE', KEYS[2], ARGV[2])
            return 1
            """, Long.class);

    // 반환: 1 교체, 2 직전 토큰(유예), 3 재사용(세션 삭제), 0 세션 없음
    private static final RedisScript<Long> ROTATE = new DefaultRedisScript<>("""
            local current = redis.call('GET', KEYS[1])
            if not current then
              return 0
            end
            if current == ARGV[1] then
              redis.call('SET', KEYS[1], ARGV[2], 'EX', ARGV[3])
              redis.call('SET', KEYS[2], ARGV[1], 'EX', ARGV[4])
              redis.call('SADD', KEYS[3], ARGV[5])
              redis.call('EXPIRE', KEYS[3], ARGV[3])
              return 1
            end
            if redis.call('GET', KEYS[2]) == ARGV[1] then
              return 2
            end
            redis.call('DEL', KEYS[1], KEYS[2])
            redis.call('SREM', KEYS[3], ARGV[5])
            return 3
            """, Long.class);

    // 로그아웃: 현재 토큰이거나, 방금 다른 탭이 교체한 직전 토큰(유예 안)이면 그 세션을 지운다.
    // 직전 토큰을 가진 쪽은 유예 뒤 재발급(재사용)으로도 어차피 세션을 끊을 수 있으므로 막을 이유가 없다.
    private static final RedisScript<Long> REVOKE = new DefaultRedisScript<>("""
            if redis.call('GET', KEYS[1]) == ARGV[1] or redis.call('GET', KEYS[2]) == ARGV[1] then
              redis.call('DEL', KEYS[1], KEYS[2])
              redis.call('SREM', KEYS[3], ARGV[2])
              return 1
            end
            return 0
            """, Long.class);

    private static final RedisScript<Long> REVOKE_ALL = new DefaultRedisScript<>("""
            local sids = redis.call('SMEMBERS', KEYS[1])
            for _, sid in ipairs(sids) do
              redis.call('DEL', ARGV[1] .. sid, ARGV[2] .. sid)
            end
            redis.call('DEL', KEYS[1])
            return #sids
            """, Long.class);

    private final StringRedisTemplate redisTemplate;
    private final long graceSeconds;

    public RefreshTokenServiceImpl(StringRedisTemplate redisTemplate,
                                   @Value("${nimn.auth.refresh.grace-seconds:10}") long graceSeconds) {
        if (graceSeconds < 1) {
            // Redis SET EX는 1초 이상이어야 한다. 0을 넣으면 재발급이 모두 실패하므로 기동 단계에서 막는다.
            throw new IllegalArgumentException("nimn.auth.refresh.grace-seconds must be at least 1");
        }
        this.redisTemplate = redisTemplate;
        this.graceSeconds = graceSeconds;
    }

    @Override
    public void createSession(String email, String sid, String jti) {
        redisTemplate.execute(CREATE, List.of(sessionKey(email, sid), indexKey(email)),
                jti, String.valueOf(SESSION_TTL.toSeconds()), sid);
    }

    @Override
    public RotationResult rotate(String email, String sid, String presentedJti, String newJti) {
        Long result = redisTemplate.execute(ROTATE,
                List.of(sessionKey(email, sid), previousKey(email, sid), indexKey(email)),
                presentedJti, newJti, String.valueOf(SESSION_TTL.toSeconds()), String.valueOf(graceSeconds), sid);
        if (result == null) return RotationResult.MISSING;
        return switch (result.intValue()) {
            case 1 -> RotationResult.ROTATED;
            case 2 -> RotationResult.ALREADY_ROTATED;
            case 3 -> RotationResult.REUSED;
            default -> RotationResult.MISSING;
        };
    }

    @Override
    public void revokeSession(String email, String sid, String jti) {
        redisTemplate.execute(REVOKE, List.of(sessionKey(email, sid), previousKey(email, sid), indexKey(email)),
                jti, sid);
    }

    @Override
    public void revokeAllSessions(String email) {
        redisTemplate.execute(REVOKE_ALL, List.of(indexKey(email)),
                "refresh:" + email + ":", "refresh-prev:" + email + ":");
    }

    private static String sessionKey(String email, String sid) {
        return "refresh:" + email + ":" + sid;
    }

    private static String previousKey(String email, String sid) {
        return "refresh-prev:" + email + ":" + sid;
    }

    private static String indexKey(String email) {
        return "refresh-sessions:" + email;
    }
}
