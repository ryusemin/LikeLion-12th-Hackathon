package com.demo.nimn.config.security;

import com.demo.nimn.entity.auth.Users;
import com.demo.nimn.filter.JWTUtil;
import com.demo.nimn.repository.auth.UserRepository;
import com.demo.nimn.service.ai.AiService;
import com.demo.nimn.service.auth.RefreshTokenService;
import com.demo.nimn.service.food.WeeklyFoodPlanService;
import com.demo.nimn.service.notification.NotificationService;
import com.siot.IamportRestClient.IamportClient;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.Date;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 실제 SecurityFilterChain을 거쳐 토큰 용도·실패 응답과 Refresh 쿠키 정책을 확인한다 (#13).
 * dev·prod 프로필에서 각각 실행하며, 쿠키의 Secure만 환경에 따라 다르다.
 */
@SpringBootTest(properties = {
        "spring.config.import=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.url=jdbc:h2:mem:nimn-token-${random.uuid};MODE=MySQL;DB_CLOSE_DELAY=-1;NON_KEYWORDS=DAY",
        "spring.datasource.username=sa",
        "spring.datasource.password="
})
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
abstract class AbstractTokenPolicyTest {

    private static final String EMAIL = "token-member@example.invalid";
    private static final String PASSWORD = "password-for-test";
    private static final String COOKIE = "refreshToken";
    private static final int SEVEN_DAYS = 7 * 24 * 60 * 60;

    @Autowired private MockMvc mockMvc;
    @Autowired private JWTUtil jwtUtil;
    @Autowired private UserRepository userRepository;
    @Autowired private BCryptPasswordEncoder passwordEncoder;
    @Value("${spring.jwt.secret}") private String jwtSecret;

    @MockitoBean private RefreshTokenService refreshTokenService;
    @MockitoBean private RedisConnectionFactory redisConnectionFactory;
    @MockitoBean private JavaMailSender javaMailSender;
    @MockitoBean private IamportClient iamportClient;
    @MockitoBean private AiService aiService;
    @MockitoBean private NotificationService notificationService;
    @MockitoBean private WeeklyFoodPlanService weeklyFoodPlanService;

    /** 이 프로필에서 Refresh 쿠키에 Secure가 붙어야 하는가. */
    abstract boolean expectSecureCookie();

    @BeforeEach
    void setUp() {
        userRepository.save(Users.builder().name("member").email(EMAIL)
                .password(passwordEncoder.encode(PASSWORD)).role("ROLE_USER").build());
    }

    @AfterEach
    void cleanUp() {
        userRepository.deleteAll();
    }

    // 토큰 용도: Access Token 자리에는 Access만, Refresh 쿠키에는 Refresh만 받는다.

    @Test
    void refreshTokenCannotBeUsedAsAccessToken() throws Exception {
        mockMvc.perform(get("/api/users").header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtUtil.createRefreshJwt(EMAIL)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_ACCESS_TOKEN"));
    }

    @Test
    void accessTokenCannotBeUsedAsRefreshCookieAndDoesNotTouchTheStoredSession() throws Exception {
        when(refreshTokenService.getRefreshToken(EMAIL)).thenReturn("stored-refresh");

        mockMvc.perform(post("/api/auth/refresh").cookie(new Cookie(COOKIE, jwtUtil.createAccessJwt(EMAIL, "ROLE_USER"))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_REFRESH_TOKEN"));

        verify(refreshTokenService, never()).deleteRefreshToken(anyString());
        verify(refreshTokenService, never()).saveRefreshToken(anyString(), anyString());
    }

    @Test
    void accessTokenAsRefreshCookieOnLogoutClearsTheCookieButNotTheStoredSession() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/logout")
                        .cookie(new Cookie(COOKIE, jwtUtil.createAccessJwt(EMAIL, "ROLE_USER"))))
                .andExpect(status().isOk())
                .andReturn();

        assertCookiePolicy(refreshSetCookie(result), 0);
        verify(refreshTokenService, never()).deleteRefreshToken(anyString());
    }

    @Test
    void legacyRefreshTokenWithoutCategoryCannotBeReissued() throws Exception {
        // #13 이전에 발급된 Refresh Token(용도 값 없음)은 Redis에 같은 값이 남아 있어도 받지 않는다.
        String legacy = Jwts.builder()
                .claim("email", EMAIL)
                .setIssuedAt(new Date())
                .setExpiration(new Date(System.currentTimeMillis() + 3_600_000))
                .signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(jwtSecret)), SignatureAlgorithm.HS256)
                .compact();
        when(refreshTokenService.getRefreshToken(EMAIL)).thenReturn(legacy);

        mockMvc.perform(post("/api/auth/refresh").cookie(new Cookie(COOKIE, legacy)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_REFRESH_TOKEN"));

        verify(refreshTokenService, never()).deleteRefreshToken(anyString());
        verify(refreshTokenService, never()).saveRefreshToken(anyString(), anyString());
    }

    @Test
    void malformedRefreshCookieIsUnauthorizedNotServerError() throws Exception {
        mockMvc.perform(post("/api/auth/refresh").cookie(new Cookie(COOKIE, "not-a-jwt")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_REFRESH_TOKEN"));
    }

    // 실패 응답: 만료·변조·형식 오류가 일관된 401이고, 토큰 원문이 로그에 남지 않는다.

    @Test
    void badAccessTokensGetConsistent401WithoutLoggingTheToken(CapturedOutput output) throws Exception {
        String valid = jwtUtil.createAccessJwt(EMAIL, "ROLE_USER");
        String tampered = valid.substring(0, valid.length() - 4) + "AAAA";
        String expired = Jwts.builder()
                .claim("email", EMAIL).claim("role", "ROLE_USER").claim("category", "access")
                .setIssuedAt(new Date(System.currentTimeMillis() - 7_200_000))
                .setExpiration(new Date(System.currentTimeMillis() - 3_600_000))
                .signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(jwtSecret)), SignatureAlgorithm.HS256)
                .compact();

        expectUnauthorized(tampered, "INVALID_ACCESS_TOKEN");
        expectUnauthorized("not.a.jwt", "INVALID_ACCESS_TOKEN");
        expectUnauthorized(expired, "ACCESS_TOKEN_EXPIRED");

        assertThat(output.getAll()).doesNotContain(tampered, expired, "not.a.jwt");
    }

    // Refresh 쿠키: 로그인·재발급·로그아웃이 같은 속성을 쓴다.

    @Test
    void loginIssuesRefreshCookieWithThePolicy() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + EMAIL + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andReturn();

        assertCookiePolicy(refreshSetCookie(result), SEVEN_DAYS);
    }

    @Test
    void reissueRotatesRefreshCookieWithThePolicy() throws Exception {
        String refresh = jwtUtil.createRefreshJwt(EMAIL);
        when(refreshTokenService.getRefreshToken(EMAIL)).thenReturn(refresh);

        MvcResult result = mockMvc.perform(post("/api/auth/refresh").cookie(new Cookie(COOKIE, refresh)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isString())
                .andReturn();

        assertCookiePolicy(refreshSetCookie(result), SEVEN_DAYS);
        verify(refreshTokenService).saveRefreshToken(any(), any());
    }

    @Test
    void logoutClearsRefreshCookieWithTheSameScope() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/logout")
                        .cookie(new Cookie(COOKIE, jwtUtil.createRefreshJwt(EMAIL))))
                .andExpect(status().isOk())
                .andReturn();

        assertCookiePolicy(refreshSetCookie(result), 0);
        verify(refreshTokenService).deleteRefreshToken(EMAIL);
    }

    // CSRF: 쿠키를 쓰는 재발급·로그아웃은 허용하지 않은 Origin에서 거부된다.

    @Test
    void cookieEndpointsRejectRequestsFromUnknownOrigins() throws Exception {
        String refresh = jwtUtil.createRefreshJwt(EMAIL);
        when(refreshTokenService.getRefreshToken(EMAIL)).thenReturn(refresh);

        mockMvc.perform(post("/api/auth/refresh").header(HttpHeaders.ORIGIN, "https://evil.example")
                        .cookie(new Cookie(COOKIE, refresh)))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/auth/logout").header(HttpHeaders.ORIGIN, "https://evil.example")
                        .cookie(new Cookie(COOKIE, refresh)))
                .andExpect(status().isForbidden());

        verify(refreshTokenService, never()).saveRefreshToken(anyString(), anyString());
        verify(refreshTokenService, never()).deleteRefreshToken(anyString());
    }

    // --- helpers ---

    private void expectUnauthorized(String token, String code) throws Exception {
        mockMvc.perform(get("/api/users").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(code));
    }

    private static String refreshSetCookie(MvcResult result) {
        List<String> cookies = result.getResponse().getHeaders(HttpHeaders.SET_COOKIE).stream()
                .filter(header -> header.startsWith(COOKIE + "="))
                .toList();
        assertThat(cookies).as("exactly one refreshToken Set-Cookie").hasSize(1);
        return cookies.get(0);
    }

    private void assertCookiePolicy(String setCookie, int maxAge) {
        assertThat(setCookie)
                .contains("Path=/")
                .contains("Max-Age=" + maxAge)
                .contains("HttpOnly")
                .contains("SameSite=Strict")
                .doesNotContain("Domain=");
        if (expectSecureCookie()) {
            assertThat(setCookie).contains("Secure");
        } else {
            assertThat(setCookie).doesNotContain("Secure");
        }
    }
}
