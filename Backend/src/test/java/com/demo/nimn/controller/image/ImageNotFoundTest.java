package com.demo.nimn.controller.image;

import com.demo.nimn.entity.image.Image;
import com.demo.nimn.filter.JWTUtil;
import com.demo.nimn.repository.image.ImageRepository;
import com.demo.nimn.service.ai.AiService;
import com.demo.nimn.service.food.WeeklyFoodPlanService;
import com.siot.IamportRestClient.IamportClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 없는 이미지는 500이 아니라 404 RESOURCE_NOT_FOUND로 답한다 (#52).
 * 이미지 조회는 공개 API이고 `<img>`가 부르므로, Accept가 이미지 형식이어도 오류 응답이 깨지지 않는지 함께 본다 (#51).
 */
@SpringBootTest(properties = {
        "spring.config.import=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.url=jdbc:h2:mem:nimn-image-${random.uuid};MODE=MySQL;DB_CLOSE_DELAY=-1;NON_KEYWORDS=DAY",
        "spring.datasource.username=sa",
        "spring.datasource.password="
})
@AutoConfigureMockMvc
@ActiveProfiles({"test", "dev"})
@ExtendWith(OutputCaptureExtension.class)
class ImageNotFoundTest {

    private static final long MISSING = 999_999L;

    @Autowired private MockMvc mockMvc;
    @Autowired private JWTUtil jwtUtil;
    @Autowired private ImageRepository imageRepository;

    @MockitoBean private IamportClient iamportClient;
    @MockitoBean private RedisConnectionFactory redisConnectionFactory;
    @MockitoBean private JavaMailSender javaMailSender;
    @MockitoBean private AiService aiService;
    @MockitoBean private WeeklyFoodPlanService weeklyFoodPlanService;

    @Test
    void missingImageIs404ForAnonymousDownload(CapturedOutput output) throws Exception {
        expectNotFound(mockMvc.perform(get("/api/image/" + MISSING)));
        expectNotFound(mockMvc.perform(get("/api/image/" + MISSING).accept(MediaType.IMAGE_PNG)));

        assertThat(output.getAll())
                .doesNotContain("처리되지 않은 예외")
                .doesNotContain("Failure in @ExceptionHandler");
    }

    @Test
    void missingImageIs404ForAdminUpdateAndDelete(CapturedOutput output) throws Exception {
        MockMultipartFile file = new MockMultipartFile("image", "a.png", "image/png", new byte[]{1, 2, 3});

        expectNotFound(mockMvc.perform(multipart(HttpMethod.PUT, "/api/image/" + MISSING).file(file).header("Authorization", admin())));
        expectNotFound(mockMvc.perform(delete("/api/image/" + MISSING).header("Authorization", admin())));

        assertThat(output.getAll()).doesNotContain("처리되지 않은 예외");
    }

    @Test
    void existingImageStillWorks() throws Exception {
        byte[] bytes = {9, 8, 7};
        Long id = imageRepository.save(Image.builder().byteImage(bytes).build()).getId();

        mockMvc.perform(get("/api/image/" + id).accept(MediaType.IMAGE_PNG))
                .andExpect(status().isOk())
                .andExpect(content().bytes(bytes));
        mockMvc.perform(delete("/api/image/" + id).header("Authorization", admin()))
                .andExpect(status().isOk())
                .andExpect(content().string("true"));
        assertThat(imageRepository.existsById(id)).isFalse();
    }

    private void expectNotFound(ResultActions result) throws Exception {
        result.andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    private String admin() {
        return "Bearer " + jwtUtil.createAccessJwt("image-admin@example.invalid", "ROLE_ADMIN");
    }
}
