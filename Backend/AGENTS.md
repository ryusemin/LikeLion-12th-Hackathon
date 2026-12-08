# Backend 작업 지침

루트 `AGENTS.md`와 함께 적용한다.

## 구조와 구현 기준

- Java 17, Spring Boot 3.5.16, Gradle Wrapper를 사용한다. 의존성의 실제 선언은 `build.gradle`을 확인한다.
- 기본 패키지는 `src/main/java/com/demo/nimn/`이다. `controller`, `service`, `repository`, `entity`, `dto` 안에서 도메인별로 코드를 나눈다.
- 요청·응답은 DTO로 구분하고 Controller는 HTTP 처리를, Service는 업무 로직을, Repository는 DB 접근을 담당하게 한다. 필요한 객체는 생성자로 주입한다.
- 여러 저장 작업의 일관성은 서비스의 트랜잭션 경계에서 검토한다. 외부 API·Redis 작업까지 DB 트랜잭션으로 원자성이 보장된다고 가정하지 않는다.
- 목록 조회에서는 데이터 양과 연관관계 쿼리를 확인한다. 성능 문제는 쿼리·측정 근거로 판단하고, 검증 없이 캐시나 병렬 처리를 추가하지 않는다.

## 인증과 예외 처리

- 현재 Access Token은 로그인·재발급 응답 JSON의 `accessToken`으로 발급하고, 일반 요청의 `Authorization: Bearer {accessToken}`에서 검증한다. 응답 위치와 요청 위치를 구분한다.
- 현재 Refresh Token은 `refreshToken` HttpOnly 쿠키로 전달한다. 로그인마다 세션(`sid`)을 따로 만들어 여러 기기 로그인을 허용하고, Redis `refresh:{email}:{sid}`에 현재 토큰의 고유 ID(`jti`)만 7일 TTL로 저장한다(직전 jti는 `refresh-prev:{email}:{sid}`, 세션 목록은 `refresh-sessions:{email}`). 인증 구조를 변경할 때는 필터·서비스·컨트롤러·프론트 호출을 함께 확인한다.
- JWT에는 용도(`category`: `access`·`refresh`)를 넣는다. 검증은 `JWTUtil.parse(token, 용도)` 한 번으로 서명·만료·용도를 함께 확인하고, HTTP 필터·WebSocket은 Access만, 재발급·로그아웃은 Refresh만 받는다. 실패 응답은 경로마다 다르다: HTTP 필터는 401 `ACCESS_TOKEN_EXPIRED`·`INVALID_ACCESS_TOKEN`, 재발급은 401 `INVALID_REFRESH_TOKEN`, 로그아웃은 깨졌거나 다른 용도의 쿠키여도 200으로 쿠키만 지우고 Redis 세션은 건드리지 않으며, WebSocket은 STOMP ERROR 후 연결을 끊는다. 어느 경로든 토큰 원문을 로그·응답에 남기지 않는다. `AbstractTokenPolicyTest`(dev·prod)에 허용·거부 검사를 넣는다(#13).
- Refresh 쿠키는 `config/security/RefreshTokenCookie`에서만 만든다(HttpOnly·`Path=/`·`SameSite=Strict`·Domain 없음). `Secure`는 기본 켜짐이고 HTTP인 로컬은 `application-dev.properties`의 `nimn.auth.cookie.secure=false`로 끈다. CSRF 토큰은 쓰지 않으며, 쿠키를 쓰는 재발급·로그아웃은 SameSite=Strict와 CORS Origin 검사로 막는다. 로컬은 프론트와 API 호스트를 `127.0.0.1`로 맞춰야 쿠키가 전송된다.
- dev/prod의 접근 규칙은 `config/security/ApiAccessRules.java` 한 곳에서 공개·회원(`authenticated`)·관리자(`ROLE_ADMIN`)로 나눈다. 새 API는 기본적으로 회원 전용이며, 공개·관리자 API는 이 파일에 경로와 HTTP 메서드를 함께 추가하고 `AbstractApiAccessControlTest`에 허용·거부 검사를 넣는다. 경로 전체가 관리자용이면 메서드 없이 지정한다. Spring MVC가 HEAD를 GET 핸들러로 실행하므로 GET만 지정하면 HEAD로 우회된다. 인가 거부는 `SecurityErrorHandler`가 401 `AUTHENTICATION_REQUIRED`·403 `ACCESS_DENIED`로 응답한다. 회원 API는 요청의 이메일 대신 `@AuthenticationPrincipal`로 대상 회원을 정하고, ID로 접근하는 데이터는 서비스에서 소유자를 확인해 남의 것이면 없는 데이터와 같은 404 `RESOURCE_NOT_FOUND`로 답한다(#8). 새 회원 API도 같은 방식으로 만들고 `ResourceOwnershipTest`에 다른 회원 데이터 접근 검사를 넣는다. 테스트 편의를 위해 인가를 더 완화하지 않는다. 로그인 확인과 관리자 권한·데이터 소유자 검증은 각각 검토한다.
- 알림 WebSocket(`/ws/notification`, SockJS+STOMP)은 HTTP 단계에서 공개이고, `websocket/CustomChannelInterceptor`가 CONNECT 프레임의 `Authorization: Bearer` Access Token을 검증해 토큰의 이메일로 Principal을 정한다. 클라이언트의 `userEmail`·`login` 값은 쓰지 않는다. 구독은 `/user/queue/**`만, 클라이언트 SEND는 모두 거부한다. 거부는 STOMP ERROR 후 연결 종료이며 `NotificationWebSocketAuthTest`에 허용·거부 검사를 넣는다(#10). 허용 Origin은 `WebSocketConfig`와 HTTP CORS 설정을 함께 맞춘다.
- 인증된 사용자 정보는 SecurityContext의 Principal을 기준으로 삼는다. 요청 본문의 이메일이나 사용자 ID만으로 타인의 데이터를 변경할 권한을 인정하지 않는다.
- 재발급·로그아웃의 비교와 교체·삭제는 `RefreshTokenServiceImpl`의 Lua 스크립트로 원자적으로 처리한다. Redis 조회·삭제·저장을 따로 호출하는 코드를 추가하지 않는다. 방금 교체된 직전 토큰(유예 `nimn.auth.refresh.grace-seconds`, 기본 10초)은 동시 요청으로 보고 세션을 지우지 않은 채 401 `REFRESH_TOKEN_ROTATED`로 답하며, 그보다 오래된 토큰은 재사용으로 보고 그 세션만 끊는다. 로그아웃은 자기 세션만, 비밀번호 재설정은 모든 세션을 지운다. 원자성은 실제 Redis가 있어야 확인되므로 `RefreshTokenRotationTest`(Testcontainers)에 검사를 넣는다(#11).
- 쿠키를 변경하면 발급·갱신·삭제의 Path·Domain과 HttpOnly·Secure·SameSite, CSRF 및 프론트 credentials 설정을 함께 검토한다.
- MVC 업무 예외는 기존 `CustomException`, `ErrorCode`, `ErrorResponse`, `GlobalExceptionHandler`를 우선 활용한다. 클라이언트에 내부 예외 메시지나 스택을 노출하지 않는다.
- `@RestControllerAdvice`가 앞단 Security 필터의 예외까지 처리한다고 가정하지 않는다. 필터 실패 응답은 해당 필터 또는 Spring Security 예외 처리 경로에서 확인한다.
- 결제 확인(`PaymentServiceImpl`)은 트랜잭션 없이 PG를 조회·환불하고, DB 반영은 `PaymentRecordService`의 짧은 트랜잭션으로 한다(#12). PG 주문번호(`merchant_uid`)·상태·금액·통화(KRW)를 서버 주문과 대조하며, 주문번호가 다르면 남의 결제일 수 있어 환불하지 않는다. 주문 상태는 `OrderRepository.changeStatus`로 현재 상태를 조건으로 걸어 바꾸고, 결제 `uid`는 유일 제약(`uk_payment_uid`)이다. 같은 `uid` 재요청은 PG를 다시 부르지 않고 기록된 결과를 돌려준다. 금액이 다르거나 이미 결제·취소된 주문의 결제는 환불해 `REFUNDED`(실패하면 `REFUND_REQUIRED`)로 기록하고, 회원 결제 목록에는 `PAID`만 보인다. 리뷰 생성은 결제 커밋 뒤 별도 트랜잭션이라 실패해도 결제는 남는다. PG 처리 뒤 DB 기록이 실패하면 500 `PAYMENT_RECORD_FAILED`와 수동 대조용 로그를 남긴다. 기존 DB 반영 절차는 `docs/development.md`에 있다. `PaymentConsistencyTest`에 PG 대체 클라이언트로 검사를 넣는다.
- 이메일 인증 성공은 가입·비밀번호 재설정 API에서 서버가 검증해야 한다. 프론트에서 인증 화면을 거쳤다는 사실을 서버 검증의 대체로 삼지 않는다. 인증번호와 인증 성공 증명(`EmailVerificationService`)은 Redis에 email·목적(`SIGNUP`·`PASSWORD_RESET`)별로 저장하며, 가입·재설정 API는 증명 토큰을 소비한 뒤에만 진행한다.

## 실행과 검증

아래 명령은 `Backend/` 디렉터리에서 실행한다. 지금까지 실행한 결과와 범위는 `../docs/verification.md`에 기록한다.

| 목적 | Windows PowerShell | Linux / CI |
| --- | --- | --- |
| 컴파일 | `.\gradlew.bat compileJava` | `./gradlew compileJava` |
| 테스트 | `.\gradlew.bat test` | `./gradlew test` |
| 특정 테스트 | `.\gradlew.bat test --tests '패키지명.테스트클래스'` | `./gradlew test --tests '패키지명.테스트클래스'` |
| 실행 JAR 생성 | `.\gradlew.bat bootJar` | `./gradlew bootJar` |
| 로컬 서버 실행 | `.\gradlew.bat bootRun` | `./gradlew bootRun` |

- 설정 진입점은 `src/main/resources/application.properties`이며 `nimn.env`를 선택적으로 읽는다. `SPRING_PROFILES_ACTIVE`, DB·JWT·메일·외부 API 설정이 필요한지 확인한다.
- 전체 로컬 실행은 저장소 루트 `compose.yaml`과 `docs/docker-development.md`를 우선 사용한다. Docker DB는 `nimn_docker`, PC 포트는 MySQL 3307·Redis 6380이며 컨테이너끼리는 mysql:3306·redis:6379로 연결한다. 기존 `Backend/compose.yml`은 인프라만 띄우는 이전 구성으로 PC 포트 3306·6379를 사용하므로 혼동하지 않는다.
- 단위 테스트에서는 외부 호출을 대체한다. 통합 테스트는 로컬·테스트 DB와 Redis를 사용하고 실제 메일·결제·AI API를 호출하지 않도록 구성한다.
- 컨텍스트 테스트는 `test` 프로필과 H2를 사용하고 `nimn.env`를 읽지 않는다. 외부 클라이언트·Redis 연결·스케줄 작업은 Mockito로 대체한다. MySQL·Redis 실제 연동이나 Security 필터까지 검증한 것으로 해석하지 않는다.
- 배포 워크플로의 `build -x test`는 테스트 통과의 증거가 아니다. 변경한 보안·업무 로직의 검증은 따로 수행한다.
- API를 변경하면 관련 Swagger 설명·응답 코드·프론트 호출을 확인한다. Swagger 설명보다 실제 응답 코드를 기준으로 판단한다.
