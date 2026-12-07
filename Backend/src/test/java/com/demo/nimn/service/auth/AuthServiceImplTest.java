package com.demo.nimn.service.auth;

import com.demo.nimn.dto.auth.TokenResponse;
import com.demo.nimn.entity.auth.Users;
import com.demo.nimn.exception.CustomException;
import com.demo.nimn.exception.ErrorCode;
import com.demo.nimn.filter.JWTUtil;

import static com.demo.nimn.filter.JWTUtil.TokenCategory.REFRESH;
import com.demo.nimn.repository.auth.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuthServiceImplTest {

    private static final String EMAIL = "member@example.invalid";
    private static final String SID = "session-1";
    private static final String JTI = "token-1";
    private static final JWTUtil.TokenClaims REFRESH_CLAIMS = new JWTUtil.TokenClaims(EMAIL, null, SID, JTI);

    @Mock private JWTUtil jwtUtil;
    @Mock private RefreshTokenService refreshTokenService;
    @Mock private UserRepository userRepository;

    private AuthServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new AuthServiceImpl(jwtUtil, refreshTokenService, userRepository);
    }

    @Test
    void missingRefreshTokenIsRejectedBeforeAnyDependencyCall() {
        assertThatThrownBy(() -> service.reissueAccessToken(null))
                .isInstanceOfSatisfying(CustomException.class,
                        exception -> assertThat(exception.getErrorCode())
                                .isEqualTo(ErrorCode.REFRESH_TOKEN_NOT_FOUND));

        verifyNoInteractions(jwtUtil, refreshTokenService, userRepository);
    }

    @Test
    void expiredRefreshTokenCannotIssueTokens() {
        when(jwtUtil.parse("expired-refresh", REFRESH)).thenThrow(new JWTUtil.InvalidTokenException(true));

        assertThatThrownBy(() -> service.reissueAccessToken("expired-refresh"))
                .isInstanceOfSatisfying(CustomException.class,
                        exception -> assertThat(exception.getErrorCode())
                                .isEqualTo(ErrorCode.INVALID_REFRESH_TOKEN));

        verifyNoInteractions(refreshTokenService, userRepository);
        verify(jwtUtil, never()).createAccessJwt(anyString(), anyString());
    }

    @Test
    void aValidRefreshRotatesTheSessionAndUsesTheCurrentDatabaseRole() {
        stubValidRefresh();
        when(refreshTokenService.rotate(eq(EMAIL), eq(SID), eq(JTI), anyString()))
                .thenReturn(RefreshTokenService.RotationResult.ROTATED);
        when(jwtUtil.createAccessJwt(EMAIL, "ROLE_USER")).thenReturn("new-access");
        when(jwtUtil.createRefreshJwt(eq(EMAIL), eq(SID), anyString())).thenReturn("new-refresh");

        TokenResponse response = service.reissueAccessToken("old-refresh");

        assertThat(response.getAccessToken()).isEqualTo("new-access");
        assertThat(response.getRefreshToken()).isEqualTo("new-refresh");
        // 새 토큰의 jti는 Redis에 저장한 새 jti와 같아야 한다.
        var stored = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(refreshTokenService).rotate(eq(EMAIL), eq(SID), eq(JTI), stored.capture());
        verify(jwtUtil).createRefreshJwt(EMAIL, SID, stored.getValue());
        assertThat(stored.getValue()).isNotEqualTo(JTI);
    }

    @Test
    void aJustRotatedTokenGetsTheRotatedCodeWithoutNewTokens() {
        stubValidRefresh();
        when(refreshTokenService.rotate(eq(EMAIL), eq(SID), eq(JTI), anyString()))
                .thenReturn(RefreshTokenService.RotationResult.ALREADY_ROTATED);

        assertThatThrownBy(() -> service.reissueAccessToken("old-refresh"))
                .isInstanceOfSatisfying(CustomException.class,
                        exception -> assertThat(exception.getErrorCode())
                                .isEqualTo(ErrorCode.REFRESH_TOKEN_ROTATED));

        verify(jwtUtil, never()).createRefreshJwt(anyString(), anyString(), anyString());
    }

    @Test
    void aReusedOrMissingSessionCannotIssueTokens() {
        stubValidRefresh();
        when(refreshTokenService.rotate(eq(EMAIL), eq(SID), eq(JTI), anyString()))
                .thenReturn(RefreshTokenService.RotationResult.REUSED, RefreshTokenService.RotationResult.MISSING);

        for (int i = 0; i < 2; i++) {
            assertThatThrownBy(() -> service.reissueAccessToken("old-refresh"))
                    .isInstanceOfSatisfying(CustomException.class,
                            exception -> assertThat(exception.getErrorCode())
                                    .isEqualTo(ErrorCode.INVALID_REFRESH_TOKEN));
        }
        verify(jwtUtil, never()).createRefreshJwt(anyString(), anyString(), anyString());
    }

    @Test
    void loginCreatesANewSessionMatchingTheIssuedToken() {
        when(jwtUtil.createAccessJwt(EMAIL, "ROLE_USER")).thenReturn("access");
        when(jwtUtil.createRefreshJwt(eq(EMAIL), anyString(), anyString())).thenReturn("refresh");

        service.loginSuccess(EMAIL, "ROLE_USER");

        var sid = org.mockito.ArgumentCaptor.forClass(String.class);
        var jti = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(jwtUtil).createRefreshJwt(eq(EMAIL), sid.capture(), jti.capture());
        verify(refreshTokenService).createSession(EMAIL, sid.getValue(), jti.getValue());
    }

    @Test
    void logoutRevokesOnlyThatSession() {
        when(jwtUtil.parse("old-refresh", REFRESH)).thenReturn(REFRESH_CLAIMS);

        service.userLogout("old-refresh");

        verify(refreshTokenService).revokeSession(EMAIL, SID, JTI);
        verifyNoMoreInteractions(refreshTokenService);
    }

    @Test
    void anUnparseableLogoutTokenDoesNotTouchAnySession() {
        when(jwtUtil.parse("invalid-refresh", REFRESH)).thenThrow(new JWTUtil.InvalidTokenException(false));

        service.userLogout("invalid-refresh");

        verifyNoInteractions(refreshTokenService, userRepository);
    }

    private void stubValidRefresh() {
        when(jwtUtil.parse("old-refresh", REFRESH)).thenReturn(REFRESH_CLAIMS);
        when(userRepository.findByEmail(EMAIL)).thenReturn(Users.builder().email(EMAIL).role("ROLE_USER").build());
    }
}
