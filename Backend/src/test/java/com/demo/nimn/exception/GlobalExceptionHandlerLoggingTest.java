package com.demo.nimn.exception;

import com.demo.nimn.service.ai.AiService;
import com.demo.nimn.service.food.WeeklyFoodPlanService;
import com.demo.nimn.service.email.EmailVerificationService;
import com.siot.IamportRestClient.IamportClient;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 예상 못한 예외는 응답에 내부 정보를 숨기되, 원인을 찾을 수 있게 서버 로그에는 남겨야 한다 (#39).
 * 실제 Security 필터 체인과 MVC 예외 처리를 거치도록 SpringBootTest + MockMvc로 확인한다.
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
class GlobalExceptionHandlerLoggingTest {

    private static final String EMAIL = "error-log@example.invalid";
    private static final String QUERY_SECRET = "query-secret-7731";

    @Autowired private MockMvc mockMvc;

    @MockitoBean private EmailVerificationService emailVerificationService;
    @MockitoBean private IamportClient iamportClient;
    @MockitoBean private RedisConnectionFactory redisConnectionFactory;
    @MockitoBean private JavaMailSender javaMailSender;
    @MockitoBean private AiService aiService;
    @MockitoBean private WeeklyFoodPlanService weeklyFoodPlanService;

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
}
