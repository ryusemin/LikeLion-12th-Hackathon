package com.demo.nimn.exception;

import com.demo.nimn.filter.JWTUtil;
import com.demo.nimn.service.ai.AiService;
import com.demo.nimn.service.food.WeeklyFoodPlanService;
import com.siot.IamportRestClient.IamportClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 업로드 크기 제한(`spring.servlet.multipart.*`)을 넘는 요청은 500이 아니라 413으로 답한다 (#49).
 * MockMvc는 멀티파트 크기 검사를 거치지 않으므로 실제 Tomcat 포트로 보낸다. 제한은 운영과 같은 설정값을 쓴다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.import=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.url=jdbc:h2:mem:nimn-upload-${random.uuid};MODE=MySQL;DB_CLOSE_DELAY=-1;NON_KEYWORDS=DAY",
        "spring.datasource.username=sa",
        "spring.datasource.password="
})
@ActiveProfiles({"test", "dev"})
@ExtendWith(OutputCaptureExtension.class)
class UploadSizeLimitTest {

    private static final String ADMIN = "upload-admin@example.invalid";
    private static final int MB = 1024 * 1024;

    @LocalServerPort private int port;
    @Autowired private JWTUtil jwtUtil;

    @MockitoBean private RedisConnectionFactory redisConnectionFactory;
    @MockitoBean private JavaMailSender javaMailSender;
    @MockitoBean private IamportClient iamportClient;
    @MockitoBean private AiService aiService;
    @MockitoBean private WeeklyFoodPlanService weeklyFoodPlanService;

    private final HttpClient client = HttpClient.newHttpClient();

    @Test
    void fileOverTheFileLimitIs413(CapturedOutput output) throws Exception {
        // 파일 10MB 제한은 넘고 요청 15MB 제한은 넘지 않는다.
        HttpResponse<String> response = upload("POST", "/api/image", 11 * MB);

        assertPayloadTooLarge(response);
        assertThat(output.getAll()).doesNotContain("처리되지 않은 예외");
    }

    @Test
    void requestOverTheRequestLimitIs413(CapturedOutput output) throws Exception {
        HttpResponse<String> response = upload("PUT", "/api/image/1", 16 * MB);

        assertPayloadTooLarge(response);
        assertThat(output.getAll()).doesNotContain("처리되지 않은 예외");
    }

    @Test
    void uploadWithinTheLimitStillWorks() throws Exception {
        HttpResponse<String> response = upload("POST", "/api/image", 1024);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).startsWith("/api/image/");
    }

    private void assertPayloadTooLarge(HttpResponse<String> response) {
        assertThat(response.statusCode()).isEqualTo(413);
        assertThat(response.body())
                .contains("\"status\":413")
                .contains("\"code\":\"PAYLOAD_TOO_LARGE\"");
    }

    private HttpResponse<String> upload(String method, String path, int fileSize) throws Exception {
        String boundary = "nimn-upload-test";
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(("--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"image\"; filename=\"a.png\"\r\n"
                + "Content-Type: image/png\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(new byte[fileSize]);
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));

        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Authorization", "Bearer " + jwtUtil.createAccessJwt(ADMIN, "ROLE_ADMIN"))
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .method(method, HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()))
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
