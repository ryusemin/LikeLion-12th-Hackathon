package com.demo.nimn.exception;

import com.demo.nimn.entity.auth.Users;
import com.demo.nimn.filter.JWTUtil;
import com.demo.nimn.repository.auth.UserRepository;
import com.demo.nimn.service.ai.AiService;
import com.demo.nimn.service.food.WeeklyFoodPlanService;
import com.demo.nimn.service.email.EmailVerificationService;
import com.siot.IamportRestClient.IamportClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.http.MediaType;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static com.demo.nimn.enums.EmailVerificationPurpose.SIGNUP;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 전역 예외 처리의 응답과 로그를 확인한다. 실제 Security 필터 체인과 MVC 예외 처리를 거치도록 SpringBootTest + MockMvc를 쓴다.
 * - 예상 못한 예외는 응답에 내부 정보를 숨기되, 원인을 찾을 수 있게 서버 로그에는 남긴다 (#39).
 * - 요청이 잘못된 경우(파라미터·본문·메서드·경로)는 500이 아니라 4xx로 답하고, 서버 오류 로그로 남기지 않는다 (#47).
 */
@SpringBootTest(properties = {
        "spring.config.import=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.url=jdbc:h2:mem:nimn-error-log-${random.uuid};MODE=MySQL;DB_CLOSE_DELAY=-1;NON_KEYWORDS=DAY",
        "spring.datasource.username=sa",
        "spring.datasource.password="
})
@AutoConfigureMockMvc
@ActiveProfiles({"test", "dev"})
@ExtendWith(OutputCaptureExtension.class)
class GlobalExceptionHandlerTest {

    private static final String EMAIL = "error-log@example.invalid";
    private static final String QUERY_SECRET = "query-secret-7731";
    private static final String MEMBER = "error-member@example.invalid";

    @Autowired private MockMvc mockMvc;
    @Autowired private JWTUtil jwtUtil;
    @Autowired private UserRepository userRepository;

    @MockitoBean private EmailVerificationService emailVerificationService;
    @MockitoBean private IamportClient iamportClient;
    @MockitoBean private RedisConnectionFactory redisConnectionFactory;
    @MockitoBean private JavaMailSender javaMailSender;
    @MockitoBean private AiService aiService;
    @MockitoBean private WeeklyFoodPlanService weeklyFoodPlanService;

    private String token;

    @BeforeEach
    void setUp() {
        if (userRepository.findByEmail(MEMBER) == null) {
            userRepository.save(Users.builder().name("m").email(MEMBER).password("unused")
                    .phoneNumber("010-0000-0002").role("ROLE_USER").build());
        }
        token = jwtUtil.createAccessJwt(MEMBER, "ROLE_USER");
    }

    @Test
    void unexpectedExceptionIsLoggedWithRequestAndStackButResponseStaysGeneric(CapturedOutput output) throws Exception {
        doThrow(new IllegalStateException("smtp connection refused"))
                .when(emailVerificationService).sendCode(EMAIL, SIGNUP);

        mockMvc.perform(post("/api/email/send").queryParam("token", QUERY_SECRET)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + EMAIL + "\",\"purpose\":\"SIGNUP\"}"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_SERVER_ERROR"))
                .andExpect(jsonPath("$.message").value("서버 내부 오류"));

        assertThat(output.getAll())
                .contains("처리되지 않은 예외: POST /api/email/send")
                .contains("java.lang.IllegalStateException: smtp connection refused")
                .contains("at com.demo.nimn.");
        // 요청 본문과 쿼리 문자열은 남기지 않는다(토큰·인증번호 같은 값이 들어올 수 있다).
        assertThat(output.getAll()).doesNotContain(QUERY_SECRET).doesNotContain(EMAIL);
    }

    @Test
    void businessExceptionsAreNotLoggedAsUnexpected(CapturedOutput output) throws Exception {
        doThrow(new CustomException(ErrorCode.EMAIL_VERIFICATION_TOO_MANY_REQUESTS))
                .when(emailVerificationService).sendCode(EMAIL, SIGNUP);

        mockMvc.perform(post("/api/email/send").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + EMAIL + "\",\"purpose\":\"SIGNUP\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("EMAIL_VERIFICATION_TOO_MANY_REQUESTS"));

        assertThat(output.getAll()).doesNotContain("처리되지 않은 예외");
    }

    @Test
    void missingRequiredParameterIsABadRequest(CapturedOutput output) throws Exception {
        mockMvc.perform(get("/api/users/isExist"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));

        assertThat(output.getAll()).doesNotContain("처리되지 않은 예외");
    }

    @Test
    void missingOrMalformedBodyIsABadRequest(CapturedOutput output) throws Exception {
        mockMvc.perform(post("/api/email/send").contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        mockMvc.perform(post("/api/email/send").contentType(MediaType.APPLICATION_JSON).content("{\"email\":"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));

        assertThat(output.getAll()).doesNotContain("처리되지 않은 예외");
    }

    @Test
    void unsupportedContentTypeIs415(CapturedOutput output) throws Exception {
        mockMvc.perform(post("/api/email/send").contentType(MediaType.TEXT_PLAIN).content("hello"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.status").value(415))
                .andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"));

        assertThat(output.getAll()).doesNotContain("처리되지 않은 예외");
    }

    @Test
    void wrongPathVariableTypeIsABadRequest(CapturedOutput output) throws Exception {
        mockMvc.perform(patch("/api/notification/not-a-number").header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));

        assertThat(output.getAll()).doesNotContain("처리되지 않은 예외");
    }

    @Test
    void unsupportedMethodIs405(CapturedOutput output) throws Exception {
        mockMvc.perform(get("/api/notification/1").header("Authorization", "Bearer " + token))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.status").value(405))
                .andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"));

        assertThat(output.getAll()).doesNotContain("처리되지 않은 예외");
    }

    @Test
    void unknownPathIs404ForASignedInMember(CapturedOutput output) throws Exception {
        mockMvc.perform(get("/api/does-not-exist").header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));

        assertThat(output.getAll()).doesNotContain("처리되지 않은 예외");
    }

    @Test
    void unknownPathStillNeedsSignInFirst() throws Exception {
        // 인가 규칙이 먼저 적용되므로 비로그인 요청은 경로가 없어도 401이다(경로 존재 여부를 드러내지 않음).
        mockMvc.perform(get("/api/does-not-exist"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
    }

    @Test
    void unacceptableResponseTypeIs406WithoutServerErrorLog(CapturedOutput output) throws Exception {
        // 클라이언트가 JSON을 받지 않는다고 해도 오류 본문은 JSON으로 보낸다(오류 응답은 Accept를 무시할 수 있다) (#51).
        for (MediaType accept : new MediaType[]{MediaType.IMAGE_PNG, MediaType.APPLICATION_XML}) {
            mockMvc.perform(get("/api/users/isExist").queryParam("email", EMAIL).accept(accept))
                    .andExpect(status().isNotAcceptable())
                    .andExpect(jsonPath("$.status").value(406))
                    .andExpect(jsonPath("$.code").value("NOT_ACCEPTABLE"));
        }

        assertThat(output.getAll())
                .doesNotContain("처리되지 않은 예외")
                .doesNotContain("Failure in @ExceptionHandler");
    }

    @Test
    void errorBodyIsWrittenEvenWhenTheClientDoesNotAcceptJson(CapturedOutput output) throws Exception {
        doThrow(new IllegalStateException("boom")).when(emailVerificationService).sendCode(EMAIL, SIGNUP);

        mockMvc.perform(post("/api/email/send").accept(MediaType.IMAGE_PNG)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + EMAIL + "\",\"purpose\":\"SIGNUP\"}"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_SERVER_ERROR"));

        assertThat(output.getAll()).doesNotContain("Failure in @ExceptionHandler");
    }
}
