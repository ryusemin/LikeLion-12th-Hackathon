package com.demo.nimn.service.payment;

import com.demo.nimn.entity.auth.Users;
import com.demo.nimn.entity.diet.DailyDiet;
import com.demo.nimn.entity.diet.FoodSelection;
import com.demo.nimn.entity.diet.WeeklyDiet;
import com.demo.nimn.entity.food.Food;
import com.demo.nimn.entity.food.NutritionFact;
import com.demo.nimn.entity.order.Order;
import com.demo.nimn.enums.PaymentStatus;
import com.demo.nimn.enums.OrderStatus;
import com.demo.nimn.filter.JWTUtil;
import com.demo.nimn.repository.auth.UserRepository;
import com.demo.nimn.repository.diet.DailyDietRepository;
import com.demo.nimn.repository.diet.FoodSelectionRepository;
import com.demo.nimn.repository.diet.WeeklyDietRepository;
import com.demo.nimn.repository.food.FoodRepository;
import com.demo.nimn.repository.order.OrderRepository;
import com.demo.nimn.repository.payment.PaymentRepository;
import com.demo.nimn.repository.review.DailyDietReviewRepository;
import com.demo.nimn.service.ai.AiService;
import com.demo.nimn.service.food.WeeklyFoodPlanService;
import com.demo.nimn.service.review.ReviewService;
import com.siot.IamportRestClient.IamportClient;
import com.siot.IamportRestClient.exception.IamportResponseException;
import com.siot.IamportRestClient.request.CancelData;
import com.siot.IamportRestClient.response.IamportResponse;
import com.siot.IamportRestClient.response.Payment;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.MvcResult;
import retrofit2.HttpException;
import retrofit2.Response;

import java.math.BigDecimal;
import java.net.SocketTimeoutException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * PG(아임포트) 결제와 내부 주문·결제 기록이 어긋나지 않는지 확인한다 (#12).
 * PG는 Mockito 대체 클라이언트로 두고, 실제 Security 필터 체인과 H2로 요청부터 DB 상태까지 본다.
 */
@SpringBootTest(properties = {
        "spring.config.import=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.url=jdbc:h2:mem:nimn-payment-${random.uuid};MODE=MySQL;DB_CLOSE_DELAY=-1;NON_KEYWORDS=DAY",
        "spring.datasource.username=sa",
        "spring.datasource.password="
})
@AutoConfigureMockMvc
@ActiveProfiles({"test", "dev"})
class PaymentConsistencyTest {

    private static final String A = "payer-a@example.invalid";
    private static final LocalDate DAY = LocalDate.of(2026, 3, 2);
    private static final long PRICE = 7000L;

    @Autowired private MockMvc mockMvc;
    @Autowired private JWTUtil jwtUtil;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserRepository userRepository;
    @Autowired private FoodRepository foodRepository;
    @Autowired private WeeklyDietRepository weeklyDietRepository;
    @Autowired private DailyDietRepository dailyDietRepository;
    @Autowired private FoodSelectionRepository foodSelectionRepository;
    @Autowired private OrderRepository orderRepository;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private DailyDietReviewRepository dailyDietReviewRepository;

    @MockitoBean private IamportClient iamportClient;
    @MockitoBean private RedisConnectionFactory redisConnectionFactory;
    @MockitoBean private JavaMailSender javaMailSender;
    @MockitoBean private AiService aiService;
    @MockitoBean private WeeklyFoodPlanService weeklyFoodPlanService;
    @MockitoSpyBean private ReviewService reviewService;
    @MockitoSpyBean private PaymentRecordService paymentRecordService;

    private String token;
    private Order order;

    @BeforeEach
    void setUp() {
        userRepository.save(Users.builder().name("a").email(A).password("unused")
                .phoneNumber("010-0000-0001").role("ROLE_USER").build());
        token = jwtUtil.createAccessJwt(A, "ROLE_USER");

        Food food = foodRepository.save(Food.builder().name("도시락").price(3500L)
                .nutritionFact(NutritionFact.builder().calories("500").build()).build());
        WeeklyDiet weekly = weeklyDietRepository.save(WeeklyDiet.builder().userEmail(A)
                .startDate(DAY).endDate(DAY.plusDays(6))
                .dailyDiets(List.of(day(food, DAY), day(food, DAY.plusDays(1)))).build());
        order = orderRepository.save(Order.builder().purchaser(A).totalPrice(PRICE).weeklyDietId(weekly.getId()).build());
    }

    private DailyDiet day(Food food, LocalDate date) {
        return DailyDiet.builder().userEmail(A).date(date).foodSelections(List.of(
                FoodSelection.builder().userEmail(A).food(food).mealTime("LUNCH").count(1).build())).build();
    }

    @AfterEach
    void cleanUp() {
        reset(iamportClient, reviewService, paymentRecordService);
        paymentRepository.deleteAll();
        orderRepository.deleteAll();
        dailyDietReviewRepository.deleteAll();
        weeklyDietRepository.deleteAll();
        dailyDietRepository.deleteAll();
        foodSelectionRepository.deleteAll();
        foodRepository.deleteAll();
        userRepository.deleteAll();
    }

    // ---- 주문과 결제 연결 ----

    @Test
    void paymentOfAnotherOrderWithTheSameAmountCannotBeLinked() throws Exception {
        Order other = orderRepository.save(Order.builder().purchaser(A).totalPrice(PRICE).weeklyDietId(order.getWeeklyDietId()).build());
        pg("imp_other", other.getId(), "paid", PRICE, "KRW");

        pay("imp_other", order.getId())
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PAYMENT_VERIFICATION_FAILED"));

        assertThat(orderStatus()).isEqualTo(OrderStatus.PENDING);
        assertThat(paymentRepository.count()).isZero();
        // 남의 결제일 수 있으니 환불하지 않는다.
        verify(iamportClient, never()).cancelPaymentByImpUid(any());
    }

    @Test
    void unpaidPaymentIsRejectedAndOrderStaysPending() throws Exception {
        pg("imp_ready", order.getId(), "ready", PRICE, "KRW");

        pay("imp_ready", order.getId())
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PAYMENT_NOT_COMPLETED"));

        assertThat(orderStatus()).isEqualTo(OrderStatus.PENDING);
        assertThat(paymentRepository.count()).isZero();
    }

    @Test
    void unknownPaymentUidIsRejected() throws Exception {
        when(iamportClient.paymentByImpUid("imp_missing")).thenThrow(httpError(404));

        pay("imp_missing", order.getId())
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PAYMENT_VERIFICATION_FAILED"));

        assertThat(orderStatus()).isEqualTo(OrderStatus.PENDING);
    }

    // ---- 정상 결제와 멱등성 ----

    @Test
    void validPaymentMarksOrderPaidAndCreatesReviewsOnce() throws Exception {
        pg("imp_ok", order.getId(), "paid", PRICE, "KRW");

        pay("imp_ok", order.getId())
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value("PAY_" + order.getId()))
                .andExpect(jsonPath("$.uid").value("imp_ok"))
                .andExpect(jsonPath("$.status").value("PAID"));

        assertThat(orderStatus()).isEqualTo(OrderStatus.PAID);
        assertThat(paymentStatuses()).containsExactly("PAID");
        assertThat(dailyDietReviewRepository.count()).isEqualTo(2);
    }

    @Test
    void repeatedRequestWithTheSamePaymentReturnsTheSameResult() throws Exception {
        pg("imp_ok", order.getId(), "paid", PRICE, "KRW");

        pay("imp_ok", order.getId()).andExpect(status().isCreated());
        pay("imp_ok", order.getId())
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value("PAY_" + order.getId()));

        assertThat(paymentRepository.count()).isEqualTo(1);
        assertThat(dailyDietReviewRepository.count()).isEqualTo(2);
        verify(iamportClient, never()).cancelPaymentByImpUid(any());
    }

    @Test
    void concurrentRequestsWithTheSamePaymentCreateOnePaymentAndOneSetOfReviews() throws Exception {
        pg("imp_ok", order.getId(), "paid", PRICE, "KRW");

        List<Integer> statuses = concurrently(8, () -> payStatus("imp_ok", order.getId()));

        assertThat(statuses).containsOnly(201);
        assertThat(paymentRepository.count()).isEqualTo(1);
        assertThat(dailyDietReviewRepository.count()).isEqualTo(2);
        verify(iamportClient, never()).cancelPaymentByImpUid(any());
    }

    // ---- 이중 결제와 결제할 수 없는 주문 ----

    @Test
    void secondChargeForAPaidOrderIsRefundedAndRecorded() throws Exception {
        pg("imp_first", order.getId(), "paid", PRICE, "KRW");
        pg("imp_second", order.getId(), "paid", PRICE, "KRW");
        refundSucceeds();

        pay("imp_first", order.getId()).andExpect(status().isCreated());
        pay("imp_second", order.getId())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PAYMENT_REFUNDED"));

        assertThat(refundedUids()).containsExactly("imp_second");
        assertThat(orderStatus()).isEqualTo(OrderStatus.PAID);
        assertThat(paymentStatuses()).containsExactlyInAnyOrder("PAID", "REFUNDED");
        assertThat(dailyDietReviewRepository.count()).isEqualTo(2);
        // 회원의 결제 목록에는 실제 결제 1건만 보인다.
        mockMvc.perform(get("/api/payment").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].uid").value("imp_first"));
    }

    @Test
    void failedRefundOfASecondChargeIsRecordedAsRefundRequired() throws Exception {
        pg("imp_first", order.getId(), "paid", PRICE, "KRW");
        pg("imp_second", order.getId(), "paid", PRICE, "KRW");
        when(iamportClient.cancelPaymentByImpUid(any())).thenThrow(new SocketTimeoutException("timeout"));

        pay("imp_first", order.getId()).andExpect(status().isCreated());
        pay("imp_second", order.getId())
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("PAYMENT_REFUND_REQUIRED"));

        assertThat(orderStatus()).isEqualTo(OrderStatus.PAID);
        assertThat(paymentStatuses()).containsExactlyInAnyOrder("PAID", "REFUND_REQUIRED");

        // 같은 요청을 다시 보내도 환불을 반복하지 않고 기록된 상태를 그대로 알린다.
        pay("imp_second", order.getId())
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("PAYMENT_REFUND_REQUIRED"));
        verify(iamportClient, times(1)).cancelPaymentByImpUid(any());
    }

    @Test
    void chargeForACancelledOrderIsRefunded() throws Exception {
        order.setStatus(OrderStatus.CANCELLED);
        orderRepository.save(order);
        pg("imp_late", order.getId(), "paid", PRICE, "KRW");
        refundSucceeds();

        pay("imp_late", order.getId())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PAYMENT_REFUNDED"));

        assertThat(orderStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(paymentStatuses()).containsExactly("REFUNDED");
        assertThat(dailyDietReviewRepository.count()).isZero();
    }

    // ---- 금액 불일치 ----

    @Test
    void amountMismatchRefundsAndCancelsTheOrder() throws Exception {
        pg("imp_cheap", order.getId(), "paid", 100L, "KRW");
        refundSucceeds();

        pay("imp_cheap", order.getId())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PAYMENT_REFUNDED"));

        assertThat(refundedUids()).containsExactly("imp_cheap");
        // 예외로 끝나도 주문 취소와 환불 기록은 남아야 한다 (이전에는 DB 취소가 롤백되고 PG 환불만 남았다).
        assertThat(orderStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(paymentStatuses()).containsExactly("REFUNDED");
        assertThat(dailyDietReviewRepository.count()).isZero();
    }

    @Test
    void currencyMismatchIsTreatedLikeAnAmountMismatch() throws Exception {
        pg("imp_usd", order.getId(), "paid", PRICE, "USD");
        refundSucceeds();

        pay("imp_usd", order.getId())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PAYMENT_REFUNDED"));

        assertThat(orderStatus()).isEqualTo(OrderStatus.CANCELLED);
    }

    @Test
    void failedRefundOfAMismatchedAmountIsRecordedAsRefundRequired() throws Exception {
        pg("imp_cheap", order.getId(), "paid", 100L, "KRW");
        when(iamportClient.cancelPaymentByImpUid(any())).thenThrow(httpError(500));

        pay("imp_cheap", order.getId())
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("PAYMENT_REFUND_REQUIRED"));

        assertThat(orderStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(paymentStatuses()).containsExactly("REFUND_REQUIRED");
    }

    // ---- PG 장애와 후속 처리 실패 ----

    @Test
    void gatewayTimeoutLeavesOrderUnchangedAndCanBeRetried() throws Exception {
        when(iamportClient.paymentByImpUid("imp_ok")).thenThrow(new SocketTimeoutException("timeout"));

        pay("imp_ok", order.getId())
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("PAYMENT_GATEWAY_ERROR"));
        assertThat(orderStatus()).isEqualTo(OrderStatus.PENDING);
        assertThat(paymentRepository.count()).isZero();

        reset(iamportClient);
        pg("imp_ok", order.getId(), "paid", PRICE, "KRW");
        pay("imp_ok", order.getId()).andExpect(status().isCreated());
        assertThat(orderStatus()).isEqualTo(OrderStatus.PAID);
    }

    @Test
    void reviewCreationFailureKeepsThePayment() throws Exception {
        pg("imp_ok", order.getId(), "paid", PRICE, "KRW");
        doThrow(new IllegalStateException("review store down")).when(reviewService).createWeeklyDietReviews(any());

        pay("imp_ok", order.getId())
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.uid").value("imp_ok"));

        assertThat(orderStatus()).isEqualTo(OrderStatus.PAID);
        assertThat(paymentStatuses()).containsExactly("PAID");
        assertThat(dailyDietReviewRepository.count()).isZero();
    }

    @Test
    void refundedAtPgButRecordFailureIsReportedWithoutLosingTheOrder() throws Exception {
        // PG 환불 성공 + DB 기록 실패: 결제 결과 저장 실패로 알리고 주문은 그대로 둔다. 로그에 수동 대조 정보를 남긴다.
        pg("imp_cheap", order.getId(), "paid", 100L, "KRW");
        refundSucceeds();
        doThrow(new DataAccessResourceFailureException("db down"))
                .when(paymentRecordService).recordRefund(any(), anyString(), anyLong(), anyBoolean(), anyBoolean());

        pay("imp_cheap", order.getId())
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("PAYMENT_RECORD_FAILED"));

        assertThat(refundedUids()).containsExactly("imp_cheap");
        assertThat(orderStatus()).isEqualTo(OrderStatus.PENDING);
        assertThat(paymentRepository.count()).isZero();
    }

    @Test
    void paymentRecordFailureCanBeRetriedWithTheSameRequest() throws Exception {
        pg("imp_ok", order.getId(), "paid", PRICE, "KRW");
        doThrow(new DataAccessResourceFailureException("db down"))
                .when(paymentRecordService).markPaid(any(), anyString(), anyLong());

        pay("imp_ok", order.getId())
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("PAYMENT_RECORD_FAILED"));
        assertThat(orderStatus()).isEqualTo(OrderStatus.PENDING);
        assertThat(paymentRepository.count()).isZero();

        doCallRealMethod().when(paymentRecordService).markPaid(any(), anyString(), anyLong());
        pay("imp_ok", order.getId()).andExpect(status().isCreated());
        assertThat(orderStatus()).isEqualTo(OrderStatus.PAID);
        assertThat(dailyDietReviewRepository.count()).isEqualTo(2);
        verify(iamportClient, never()).cancelPaymentByImpUid(any());
    }

    @Test
    void refundRejectedBecauseAlreadyCancelledAtPgIsRecordedAsRefunded() throws Exception {
        // 동시 요청이 먼저 환불하면 PG는 "이미 취소됨"으로 거절한다. PG 상태를 다시 확인해 환불 필요로 잘못 남기지 않는다.
        IamportResponse<Payment> paid = pgResponse("imp_cheap", order.getId(), "paid", 100L, "KRW");
        IamportResponse<Payment> cancelled = pgResponse("imp_cheap", order.getId(), "cancelled", 100L, "KRW");
        when(iamportClient.paymentByImpUid("imp_cheap")).thenReturn(paid, cancelled);
        when(iamportClient.cancelPaymentByImpUid(any())).thenThrow(httpError(400));

        pay("imp_cheap", order.getId())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PAYMENT_REFUNDED"));

        assertThat(paymentStatuses()).containsExactly("REFUNDED");
    }

    @Test
    void recordedPaymentOfAnotherOrderCannotBeReplayedForThisOrder() throws Exception {
        Order other = orderRepository.save(Order.builder().purchaser(A).totalPrice(PRICE).weeklyDietId(order.getWeeklyDietId())
                .status(OrderStatus.PAID).build());
        paymentRepository.save(com.demo.nimn.entity.payment.Payment.builder().id("PAY_" + other.getId()).uid("imp_other")
                .orderId(other.getId()).purchaser(A).totalPrice(PRICE).status(PaymentStatus.PAID).build());

        pay("imp_other", order.getId())
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PAYMENT_VERIFICATION_FAILED"));

        assertThat(orderStatus()).isEqualTo(OrderStatus.PENDING);
        verify(iamportClient, never()).paymentByImpUid(any());
    }

    @Test
    void laterSuccessfulRefundUpgradesARefundRequiredRecord() {
        // 동시 요청 A가 환불 실패로 REFUND_REQUIRED를 먼저 기록한 뒤, B의 환불이 성공한 경우.
        paymentRepository.save(com.demo.nimn.entity.payment.Payment.builder().id("REFUND_imp_race").uid("imp_race")
                .orderId(order.getId()).purchaser(A).totalPrice(100L).status(PaymentStatus.REFUND_REQUIRED).build());

        assertThat(paymentRecordService.recordRefund(order, "imp_race", 100L, true, true).getStatus())
                .isEqualTo(PaymentStatus.REFUNDED);
        assertThat(paymentStatuses()).containsExactly("REFUNDED");

        // 환불 완료 기록은 나중의 실패 관측으로 되돌리지 않는다.
        assertThat(paymentRecordService.recordRefund(order, "imp_race", 100L, false, true).getStatus())
                .isEqualTo(PaymentStatus.REFUNDED);
        assertThat(paymentStatuses()).containsExactly("REFUNDED");
    }

    @Test
    void reconfirmingAfterThePaidRecordWasDeletedRestoresItInsteadOfRefunding() throws Exception {
        pg("imp_ok", order.getId(), "paid", PRICE, "KRW");
        pay("imp_ok", order.getId()).andExpect(status().isCreated());
        paymentRepository.deleteById("PAY_" + order.getId());

        pay("imp_ok", order.getId())
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value("PAY_" + order.getId()))
                .andExpect(jsonPath("$.status").value("PAID"));

        verify(iamportClient, never()).cancelPaymentByImpUid(any());
        assertThat(orderStatus()).isEqualTo(OrderStatus.PAID);
        assertThat(paymentStatuses()).containsExactly("PAID");
        assertThat(dailyDietReviewRepository.count()).isEqualTo(2);
    }

    @Test
    void legacyPaymentWithoutStatusIsShownAsPaid() throws Exception {
        paymentRepository.save(com.demo.nimn.entity.payment.Payment.builder().id("PAY_LEGACY").uid("imp_legacy")
                .purchaser(A).totalPrice(PRICE).build());

        mockMvc.perform(get("/api/payment").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].status").value("PAID"));
    }

    // ---- helpers ----

    private void pg(String impUid, String merchantUid, String status, long amount, String currency) throws Exception {
        IamportResponse<Payment> response = pgResponse(impUid, merchantUid, status, amount, currency);
        when(iamportClient.paymentByImpUid(impUid)).thenReturn(response);
    }

    private static IamportResponse<Payment> pgResponse(String impUid, String merchantUid, String status, long amount, String currency) {
        Payment payment = mock(Payment.class);
        when(payment.getImpUid()).thenReturn(impUid);
        when(payment.getMerchantUid()).thenReturn(merchantUid);
        when(payment.getStatus()).thenReturn(status);
        when(payment.getAmount()).thenReturn(BigDecimal.valueOf(amount));
        when(payment.getCurrency()).thenReturn(currency);
        return response(payment);
    }

    private void refundSucceeds() throws Exception {
        Payment cancelled = mock(Payment.class);
        when(cancelled.getStatus()).thenReturn("cancelled");
        IamportResponse<Payment> response = response(cancelled);
        when(iamportClient.cancelPaymentByImpUid(any())).thenReturn(response);
    }

    @SuppressWarnings("unchecked")
    private static IamportResponse<Payment> response(Payment payment) {
        IamportResponse<Payment> response = mock(IamportResponse.class);
        when(response.getCode()).thenReturn(0);
        when(response.getResponse()).thenReturn(payment);
        return response;
    }

    private static IamportResponseException httpError(int status) {
        Response<?> response = Response.error(status, okhttp3.ResponseBody.create("{}", okhttp3.MediaType.get("application/json")));
        return new IamportResponseException("error", new HttpException(response));
    }

    private List<String> refundedUids() throws Exception {
        ArgumentCaptor<CancelData> captor = ArgumentCaptor.forClass(CancelData.class);
        verify(iamportClient, times(1)).cancelPaymentByImpUid(captor.capture());
        List<String> uids = new ArrayList<>();
        for (CancelData data : captor.getAllValues()) {
            java.lang.reflect.Field uid = CancelData.class.getDeclaredField("imp_uid");
            uid.setAccessible(true);
            uids.add((String) uid.get(data));
        }
        return uids;
    }

    private ResultActions pay(String impUid, String orderId) throws Exception {
        return mockMvc.perform(post("/api/payment").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"paymentUid\":\"" + impUid + "\",\"orderId\":\"" + orderId + "\"}"));
    }

    private int payStatus(String impUid, String orderId) throws Exception {
        MvcResult result = pay(impUid, orderId).andReturn();
        return result.getResponse().getStatus();
    }

    private OrderStatus orderStatus() {
        return orderRepository.findById(order.getId()).orElseThrow().getStatus();
    }

    private List<String> paymentStatuses() {
        return jdbc.queryForList("SELECT status FROM t_payment", String.class);
    }

    private static <T> List<T> concurrently(int count, Callable<T> task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(count);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<T>> futures = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return task.call();
                }));
            }
            start.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) {
                results.add(future.get());
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }
}
