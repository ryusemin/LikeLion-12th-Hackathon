package com.demo.nimn.config.security;

import com.demo.nimn.entity.auth.Users;
import com.demo.nimn.repository.auth.UserRepository;
import com.demo.nimn.service.ai.AiService;
import com.demo.nimn.service.email.EmailVerificationService;
import com.demo.nimn.service.food.WeeklyFoodPlanService;
import com.demo.nimn.service.notification.NotificationService;
import com.siot.IamportRestClient.IamportClient;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.junit.jupiter.api.condition.EnabledIf;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * 실제 Redis(Testcontainers)와 실제 SecurityFilterChain으로 Refresh Token 교체·재사용 탐지·세션 무효화를 확인한다 (#11).
 * 정책: 로그인마다 별도 세션(여러 기기 허용). 재발급은 세션의 현재 토큰과 비교해 원자적으로 교체한다.
 * 방금 교체된 직전 토큰(유예 시간 안)은 동시 요청으로 보고 세션을 지우지 않으며, 그보다 오래된 토큰은 재사용으로 보고 그 세션만 끊는다.
 */
@Testcontainers
@EnabledIf("dockerAvailable")
@SpringBootTest(properties = {
        "spring.config.import=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.url=jdbc:h2:mem:nimn-rotation-${random.uuid};MODE=MySQL;DB_CLOSE_DELAY=-1;NON_KEYWORDS=DAY",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "nimn.auth.refresh.grace-seconds=3"
})
@AutoConfigureMockMvc
@ActiveProfiles({"test", "dev"})
class RefreshTokenRotationTest {

    private static final String EMAIL = "rotation-member@example.invalid";
    private static final String PASSWORD = "password-for-test";
    private static final String COOKIE = "refreshToken";

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
            .withExposedPorts(6379);

    /**
     * Docker가 없는 곳(백엔드 Docker 이미지 빌드 등)에서는 건너뛴다.
     * CI는 NIMN_REQUIRE_DOCKER_TESTS=true라 Docker가 없으면 건너뛰지 않고 실패한다.
     */
    static boolean dockerAvailable() {
        boolean available = DockerClientFactory.instance().isDockerAvailable();
        if (!available && "true".equals(System.getenv("NIMN_REQUIRE_DOCKER_TESTS"))) {
            throw new IllegalStateException("Docker is required for RefreshTokenRotationTest (NIMN_REQUIRE_DOCKER_TESTS=true)");
        }
        return available;
    }

    @DynamicPropertySource
    static void redisProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private UserRepository userRepository;
    @Autowired private BCryptPasswordEncoder passwordEncoder;
    @Autowired private StringRedisTemplate redisTemplate;

    @MockitoBean private EmailVerificationService emailVerificationService;
    @MockitoBean private JavaMailSender javaMailSender;
    @MockitoBean private IamportClient iamportClient;
    @MockitoBean private AiService aiService;
    @MockitoBean private NotificationService notificationService;
    @MockitoBean private WeeklyFoodPlanService weeklyFoodPlanService;

    @BeforeEach
    void setUp() {
        userRepository.save(Users.builder().name("member").email(EMAIL)
                .password(passwordEncoder.encode(PASSWORD)).role("ROLE_USER").build());
    }

    @AfterEach
    void cleanUp() {
        userRepository.deleteAll();
        redisTemplate.execute(connection -> {
            connection.serverCommands().flushAll();
            return null;
        }, true);
    }

    @Test
    void everyRotationIssuesANewJtiWithinTheSameSession() throws Exception {
        // 같은 초에 연속으로 교체해도 토큰마다 고유 ID(jti)가 새로 생기고, 세션 ID(sid)는 유지된다.
        String first = login();
        String second = refreshCookie(refresh(first));
        String third = refreshCookie(refresh(second));

        assertThat(List.of(claim(first, "jti"), claim(second, "jti"), claim(third, "jti")))
                .doesNotContainNull()
                .doesNotHaveDuplicates();
        assertThat(claim(second, "sid")).isNotNull().isEqualTo(claim(first, "sid")).isEqualTo(claim(third, "sid"));
    }

    @Test
    void twoDevicesKeepIndependentSessions() throws Exception {
        String deviceA = login();
        // jti가 생긴 뒤에는 필요 없지만, 예전 코드(같은 초면 같은 토큰)에서 이 테스트가 실패를 재현하도록 다른 초에 로그인한다.
        Thread.sleep(1_100);
        String deviceB = login();

        assertStatus(refresh(deviceA), 200);
        assertStatus(refresh(deviceB), 200);
    }

    @Test
    void staleTokenWithinGraceIsRejectedWithoutEndingTheSession() throws Exception {
        String original = login();
        String rotated = refreshCookie(refresh(original));

        // 다른 탭이 방금 교체하기 전의 쿠키로 보낸 요청. 세션을 지우지 않고 다시 시도하라고 알린다.
        MvcResult stale = refresh(original);
        assertStatus(stale, 401);
        assertThat(stale.getResponse().getContentAsString()).contains("REFRESH_TOKEN_ROTATED");

        assertStatus(refresh(rotated), 200);
    }

    @Test
    void reusingAnOldTokenAfterGraceEndsOnlyThatSession() throws Exception {
        String deviceA = login();
        String deviceB = login();
        String rotatedA = refreshCookie(refresh(deviceA));

        Thread.sleep(3_500); // 유예 시간(테스트 3초)이 지난 뒤의 재사용은 탈취로 본다.

        MvcResult reused = refresh(deviceA);
        assertStatus(reused, 401);
        assertThat(reused.getResponse().getContentAsString()).contains("INVALID_REFRESH_TOKEN");
        assertStatus(refresh(rotatedA), 401); // 그 세션은 끊긴다.
        assertStatus(refresh(deviceB), 200); // 다른 기기 세션은 유지된다.
    }

    @Test
    void concurrentRefreshesWithTheSameTokenRotateExactlyOnce() throws Exception {
        // 결과(1건 교체, 나머지 ROTATED)는 요청이 순서대로 처리돼도 같다. 원자성 자체는 비교와 교체를
        // Lua 스크립트 하나로 실행하는 구조로 보장하고, 이 테스트는 동시 요청이 세션을 끊지 않는지를 확인한다.
        String original = login();
        int requests = 8;
        ExecutorService pool = Executors.newFixedThreadPool(requests);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<MvcResult>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < requests; i++) {
                Callable<MvcResult> call = () -> {
                    start.await();
                    return refresh(original);
                };
                futures.add(pool.submit(call));
            }
            start.countDown();

            List<MvcResult> results = new ArrayList<>();
            for (Future<MvcResult> future : futures) {
                results.add(future.get());
            }
            List<MvcResult> succeeded = results.stream().filter(r -> r.getResponse().getStatus() == 200).toList();
            assertThat(succeeded).hasSize(1);
            assertThat(results.stream().filter(r -> r.getResponse().getStatus() == 401))
                    .hasSize(requests - 1)
                    .allSatisfy(r -> assertThat(r.getResponse().getContentAsString()).contains("REFRESH_TOKEN_ROTATED"));

            // 동시 요청이 세션을 지우지 않았으므로, 이긴 요청이 받은 새 토큰으로 계속 쓸 수 있다.
            assertStatus(refresh(refreshCookie(succeeded.get(0))), 200);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void logoutEndsOnlyItsOwnSession() throws Exception {
        String deviceA = login();
        String deviceB = login();

        logout(deviceA);

        assertStatus(refresh(deviceA), 401);
        assertStatus(refresh(deviceB), 200);
    }

    @Test
    void logoutWithAJustRotatedTokenStillEndsTheSession() throws Exception {
        // 다른 탭이 로그아웃 직전에 재발급한 경우다. 로그아웃은 유예 안의 직전 토큰으로도 그 세션을 끝낸다.
        String original = login();
        String rotated = refreshCookie(refresh(original));

        logout(original);

        assertStatus(refresh(rotated), 401);
    }

    @Test
    void passwordResetEndsEverySessionOfTheMember() throws Exception {
        String deviceA = login();
        String deviceB = login();

        assertStatus(mockMvc.perform(put("/api/users/reset-password").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + EMAIL + "\",\"newPassword\":\"new-password-for-test\","
                        + "\"emailVerificationToken\":\"proof\"}"))
                .andReturn(), 200);

        assertStatus(refresh(deviceA), 401);
        assertStatus(refresh(deviceB), 401);
    }

    // --- helpers ---

    private String login() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + EMAIL + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andReturn();
        assertStatus(result, 200);
        return refreshCookie(result);
    }

    private MvcResult refresh(String refreshToken) throws Exception {
        return mockMvc.perform(post("/api/auth/refresh").cookie(new Cookie(COOKIE, refreshToken))).andReturn();
    }

    private void logout(String refreshToken) throws Exception {
        assertStatus(mockMvc.perform(post("/api/auth/logout").cookie(new Cookie(COOKIE, refreshToken))).andReturn(), 200);
    }

    private static String refreshCookie(MvcResult result) {
        return result.getResponse().getHeaders(HttpHeaders.SET_COOKIE).stream()
                .filter(header -> header.startsWith(COOKIE + "="))
                .map(header -> header.substring(COOKIE.length() + 1, header.indexOf(';')))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no refreshToken cookie"));
    }

    /** 서명은 서버가 검증하므로 여기서는 JWT payload만 읽는다. */
    private static String claim(String jwt, String name) throws Exception {
        String payload = new String(java.util.Base64.getUrlDecoder().decode(jwt.split("\\.")[1]),
                java.nio.charset.StandardCharsets.UTF_8);
        com.fasterxml.jackson.databind.JsonNode node = new com.fasterxml.jackson.databind.ObjectMapper().readTree(payload).get(name);
        return node == null ? null : node.asText();
    }

        private static void assertStatus(MvcResult result, int status) throws Exception {
        assertThat(result.getResponse().getStatus())
                .as(result.getResponse().getContentAsString())
                .isEqualTo(status);
    }
}
