# 개발 환경 검증 기록

## 환경

- 검증일: 2026-11-02
- 기준 코드: `feat/global-exception-handler`의 `4c4f5ad` 및 현재 작업 트리의 준비 작업
- OS·셸: Windows, PowerShell
- Java: Temurin JDK 17.0.20.1
- Gradle: Wrapper 8.14
- Node.js: 24.22.2
- npm: 11.19.1

공식 배포본의 SHA-256을 확인한 후 `.local-tools/`에 JDK·Node를 풀어 사용했다. 전역 Java·Node는 변경하지 않았다. 다운로드·의존성 설치 및 Gradle/Jest의 샌드박스 권한 오류는 승인된 실행으로 재시도했다. `.local-tools/`는 Git에서 제외한다.

## 결과

| 작업 | 작업 디렉터리·명령 | 결과 |
| --- | --- | --- |
| 프론트 설치 | `Frontend`: `npm ci --no-audit --no-fund` | 성공, 기존 의존성 버전 유지 |
| 프론트 테스트 | `Frontend`: `npm run test:ci` | 3개 통과 |
| 프론트 빌드 | `Frontend`: `npm run build` | 성공, 기존 lint 경고 있음 |
| 백엔드 테스트·JAR | `Backend`: `gradlew.bat test bootJar --no-daemon --console=plain` | 13개 통과, 실행 JAR 생성 |

위 표는 최초 Windows 실행 결과다. Linux 컨테이너에서의 후속 검증은 아래 Docker 항목을 참고한다. 호스트 Gradle 테스트 보고서는 `Backend/build/reports/tests/test/index.html`, 결과 XML은 `Backend/build/test-results/test/`에서 확인할 수 있다. 생성물은 Git에서 제외한다.

2026-11-02 브랜치 분리·커밋 직전 `scripts/verify.ps1 -Target All`을 다시 실행해 종료 코드 0을 확인했다. 백엔드 테스트·JAR 작업은 Gradle의 `UP-TO-DATE` 결과로 기존 검증 산출물을 재사용했고, 프론트 테스트 3개와 빌드는 다시 실행되어 통과했다. lint는 오류 0개·경고 32개다. 이번 테스트 실행에는 기존 act API deprecation 외에 Header 비동기 상태 갱신의 act 경고도 출력되어 후속 정리가 필요하다. 샌드박스 내 첫 실행은 Gradle 데몬 연결에 실패했으며 승인된 외부 실행에서 전체 검증을 마쳤다.

## 해결한 실행 문제

- 기존 프론트 build의 `GENERATE_SOURCEMAP=false` 셸 문법은 Windows에서 실패했다. 옵션을 `.env.production`으로 옮기고 build를 `react-scripts build`로 통일했다. 생성된 소스맵은 0개였다.
- Jest 27이 Swiper 11의 exports·ESM 경로를 해석하지 못했다. 테스트에서 설치된 Swiper의 실제 파일을 매핑하고 해당 패키지의 ESM을 변환하도록 설정했다. 화면 컴포넌트 전체를 가짜로 바꾸지는 않았다.
- 기본 프론트 테스트는 현재 앱에 없는 `learn react` 문구를 검사했다. 실제 비로그인 화면과 로그인 진입·입력값 동작을 검증하도록 교체했다.
- 기존 백엔드 테스트는 로컬 `nimn.env`와 MySQL을 읽어 통과했다. 이후 H2·테스트 프로필·Mockito 대체로 분리해 그 파일이나 실행 중인 MySQL·Redis 없이 검증하도록 변경했다. 기존 로컬 설정 파일은 수정하지 않았다.
- H2에서 `DAY` 컬럼이 예약어여서 스키마 생성 경고가 발생했다. 테스트 DB에만 `NON_KEYWORDS=DAY`를 적용하고, DDL 오류가 발생하면 테스트가 실패하도록 설정했다.

## 테스트가 확인하는 것

| 테스트 | 확인 범위 |
| --- | --- |
| `NimnApplicationTests` 1개 | H2로 컨텍스트 초기화, 실제 접속 URL 확인, 스키마 생성 오류 시 실패 |
| `AuthServiceImplTest` 7개 | 누락·만료·폐기·불일치 토큰 거부, 유효 토큰 교체와 현재 권한 사용, 로그아웃 폐기·파싱 실패 처리 |
| `AuthControllerTest` 5개 | Access Token JSON과 HttpOnly 쿠키 계약, 누락 토큰 401, 내부 오류 메시지 비노출, 로그아웃 쿠키 제거 |
| `App.test.js` 3개 | 비로그인 추천 식단 표시, 주문 진입 시 로그인 이동, 빈 입력에서 로그인 API 호출 방지 |

컨텍스트 테스트에서는 Redis 연결·메일·결제·AI 클라이언트와 스케줄 작업을 Mockito로 대체한다. 프론트 테스트의 fetch는 모의 응답을 사용한다. 인증 컨트롤러 테스트는 MockMvc standalone 방식이므로 Security 필터·URL 인가 정책을 검증한 것은 아니다. 인증 서비스 테스트도 서명 암호화나 Redis 원자성을 검증하지 않는다.

최종 백엔드 실행에서는 프로세스에 `SPRING_PROFILES_ACTIVE=prod`, `SPRING_DATASOURCE_URL=jdbc:mysql://127.0.0.1:1/must_not_be_used`, MySQL 드라이버를 의도적으로 지정했다. 테스트는 이 값보다 우선하는 테스트 프로퍼티로 H2를 사용했고 13개가 모두 통과했다. 잘못 상속된 일반 프로필·DB 환경변수에 대한 격리를 확인한 것이며, 모든 형태의 외부 설정을 감사했다는 의미는 아니다.

## 남은 제약

### Swagger 명세 생성 오류 복구 (2026-11-02)

- 기존 Spring Boot 3.5.0 + springdoc 2.2.0에서 `/api-docs` 요청이 500을 반환했다. 실제 MVC와 전역 예외 처리기를 포함하는 테스트에서 `ControllerAdviceBean(Object)`의 `NoSuchMethodError`로 재현했다.
- Spring Boot를 3.5.16, springdoc을 2.10.0으로 맞췄다. [공식 호환표](https://springdoc.org/v2/#_what_is_the_compatibility_matrix_of_springdoc_openapi_with_spring_boot) 및 [springdoc 2.10.0 릴리스](https://github.com/springdoc/springdoc-openapi/releases/tag/v2.10.0)의 빌드 기준 조합이다. Java 17은 유지한다.
- springdoc만 2.9.1 또는 2.10.0으로 올리고 Boot 3.5.0을 유지하면 정적 리소스 경로 결합에서 `PatternParseException`으로 컨텍스트 시작이 실패했다. Boot 패치 버전을 함께 맞춰 해결했다. 전역 경로 매칭 설정이나 예외 처리기를 우회하지 않았다.
- `scripts/verify.ps1 -Target Backend` 종료 코드 0: 백엔드 테스트 14개와 `bootJar` 통과. 새 회귀 테스트는 `/api-docs`의 200 응답, OpenAPI 버전 및 `/users` 경로 생성을 확인한다.
- MVC 회귀 테스트는 필터를 제외하므로 인증·인가 검증을 의미하지 않는다. 기존 H2·외부 연동 대체 범위도 동일하다.
- 수정된 JAR를 로컬 MySQL의 `nimn_local`과 Redis를 사용하는 dev 프로필로 재시작했다. 실제 HTTP에서 `/api-docs`(OpenAPI 3.1.0, 경로 35개), `/api-docs/swagger-config`, `/docs`, `/swagger-ui/swagger-ui-bundle.js` 모두 200을 확인했다. dev 프로필의 명세에는 기존 설정에 따라 `/api` 접두사가 붙으며, test 프로필의 회귀 테스트 경로에는 붙지 않는다. 실제 업무 API나 브라우저의 Try it out을 호출한 검증은 아니다.

### 공통 제약

- H2의 MySQL 호환 모드는 실제 MySQL의 SQL·트랜잭션·동시성 검증을 대신하지 않는다. 실제 Redis TTL·Rotation 경쟁 조건과 함께 후속 통합 테스트가 필요하다.
- 기존 lint 경고(미사용 변수, Hook 의존성, 이미지 alt 누락), Browserslist 데이터 경고, 일부 라이브러리·Gradle의 deprecated 경고가 남아 있다. 숨기거나 전체 업그레이드로 범위를 확대하지 않았다.
- React Testing Library 13이 React 18.3에서 deprecated act API를 사용한다는 경고가 남는다. 테스트가 유발한 비동기 상태 갱신은 기다리도록 정리했다.
- npm 설치 시 오래된 전이 의존성 경고가 있다. 이번 실행은 보안 취약점 전체 감사가 아니며 의존성 일괄 업데이트도 하지 않았다.
- 프론트 주소는 아래와 같이 환경별로 분리했지만 이전 쿠키 기반 인증은 그대로다. 로컬 dev 서버 기동과 Swagger HTTP 응답은 위와 같이 확인했지만, 로그인 전체 연동, 서버 운영 기동, 실제 메일·AI·결제 요청은 검증하지 않았다.
- PR 검증 CI와 Codex 실행 Actions의 설정·로컬 검증은 [자동 검증 안내](ci-and-actions.md)에 기록했다. 원격 CI·앱 UI 확인은 아직 수행하지 않았다. 기존 배포 워크플로는 테스트 통과를 보장하지 않는다.

## 프론트 환경별 주소 분리 (2026-11-02)

- HTTP·이미지·SockJS·결제 복귀 주소의 운영 도메인 하드코딩을 공통 `endpoints.js` 호출로 교체했다. `.env.development`, `.env.production`, `.env.test`와 개인 설정용 `.env.example`을 제공한다.
- `scripts/verify.ps1 -Target Frontend` 종료 코드 0: lint 오류 0개·기존 경고 32개, 프론트 테스트 6개, 배포 빌드 성공.
- 신규 테스트는 로컬/배포 주소 선택, 이미지·결제 복귀 경로, WebSocket 사용자 이메일 인코딩 및 필수 API 주소 누락을 확인한다. 실제 외부 서비스에 접속하지 않는다.
- 백엔드 예제는 기존 `nimn.env`의 키 13개를 모두 포함하는지 값 출력 없이 비교했다. 원본 `nimn.env`는 수정하지 않았다.
- 사용자 요청 범위에 따라 로그인·재발급·로그아웃 구현은 변경하지 않았다.
- 개발 서버 재시작 후 `/`의 HTTP 200과 실제 번들의 로컬 API 주소 포함·운영 도메인 미포함을 확인했다. 배포 빌드는 운영 도메인 포함·로컬 API 주소 미포함을 확인했다. 실제 로그인·결제·메일·AI 요청은 실행하지 않았다.

## 전체 Docker 개발 환경 (2026-11-03)

- 루트 Compose로 frontend/backend/mysql/redis를 모두 실행했다. 네 서비스가 healthy이며, Windows의 이전 Node·Java 프로세스만 종료해 포트를 전환했다. Windows MySQL80과 이전 Redis 컨테이너는 유지한다.
- Linux 이미지 빌드에서 기존 백엔드 테스트 14개(실패·스킵 0개)와 `bootJar`, 프론트 `lint` 및 테스트 6개가 통과했다. 프론트 기존 lint 경고 32개와 라이브러리 경고는 남아 있다.
- 호스트에서 `/`(3000), `/docs`, `/api-docs`(8080) HTTP 200과 컨테이너 Redis PONG, Docker MySQL `nimn_docker` 접속을 확인했다.
- MySQL·Redis 전용 볼륨 연결을 확인했다. Redis 검증용 키는 재시작 후 유지됐으며 확인 후 제거했다. 기존 DB 데이터 이관이나 전체 DB 복구 시험을 한 것은 아니다.
- 프론트 소스에 임시 주석을 추가해 마운트·변경 감지·자동 재컴파일을 확인하고 원복했다. 브라우저의 전체 로그인 흐름이나 시각적 UI 검증은 아니다.
- `.env` 생성·기존 파일 보존·난수 길이·Git 제외를 확인했다. 실제 비밀값은 빌드 컨텍스트에서 제외하며 출력하지 않았다.
- Docker healthcheck는 포트/프로세스 기동 범위이며 인증·권한·결제 검증을 대신하지 않는다. 운영 배포와 실제 외부 연동은 변경하지 않았다.

## 검증 작업 흐름 추가 (2026-11-03)

- [공통 절차](verification-workflow.md)와 작업 기록 양식, Codex·Claude Code의 `verify-project` Skill을 추가했다. 두 Skill의 frontmatter 검사와 독립 판단 시나리오 검토를 통과했다. 도구의 실제 자동 선택이나 Claude Code 실행은 확인하지 않았다.
- 기존 전체 검증은 종료 코드 0이다. 백엔드는 기존 14개 테스트 결과를 Gradle이 재사용했고 JAR 생성 태스크가 성공했다. 프론트는 Jest 6개·배포 빌드·lint 오류 0개이며 기존 경고 32개는 남는다.
- Chromium에서 홈→주문→로그인 이동, 빈 로그인 경고·POST 미호출, 가입 초기 버튼 제한 등 3개가 통과했다. 독립 리뷰에서 기존 서버 재사용 문제를 발견해, 현재 소스로 전용 3001번 서버를 띄우도록 수정하고 3개를 다시 통과했다.
- 실행 상태 스크립트에서 네 서비스 healthy, 홈·Swagger·OpenAPI HTTP 200, Redis PONG을 확인했다. 서비스 누락(JSON 배열)·unhealthy(JSONL) 상황은 격리 검사 2개로 HTTP 검사 전 실패와 작업 경로 복원을 확인했다.
- actionlint와 로컬 환경 TOML 검사가 통과했다. 원격 GitHub CI는 아직 실행하지 않았다. 실제 인증·가입·메일·결제 연동 검증은 포함하지 않는다.
- Skill 없는 사전 판단 시나리오에서도 검증 범위 과장 없이 답했다. Skill 추가로 판단력이 개선됐다고 단정하지 않으며, 공통 절차와 프로젝트 명령을 재사용하는 진입점으로 둔다.

## 이메일 인증 증명 검증 (#6, 2026-11-19)

- 범위: 인증번호와 인증 성공 증명을 세션에서 Redis로 옮겼다. 증명은 email·목적(`SIGNUP`·`PASSWORD_RESET`)에 묶인 10분짜리 일회용 토큰이다. 가입·비밀번호 재설정은 이 토큰을 원자적으로 소비(`GETDEL`)해야 진행한다. 인증번호는 발급 기준 3분 유효, 확인 5회 제한, 재발송 60초 간격이다. 재설정 성공 시 Refresh Token을 폐기한다.
- 재설정은 증명 확인을 비밀번호 중복 검사보다 먼저 한다. 증명 없이 "중복" 응답으로 현재 비밀번호를 맞혀 보는 경로를 막기 위해서다.
- `scripts/verify.ps1 -Target All` 종료 코드 0: 백엔드 테스트 36개(신규 22개)·`bootJar`, 프론트 lint 오류 0개(기존 경고 32개)·Jest 8개(신규 2개)·빌드, Chromium 3개 통과.
- `EmailProofSecurityTest`는 dev 프로필의 Security 필터와 `/api` 경로로 증명 없는 재설정·가입이 403이고 비밀번호·회원이 변하지 않음을 확인한다. 재설정의 증명 확인을 임시로 끄면 이 테스트와 서비스 테스트 4개가 실패하는 것을 확인하고 원복했다.
- 실제 연동(2026-11-20): 루트 `compose.yaml`의 backend·MySQL 8.4·Redis 7.4.12에서 `/api` 경로로 직접 호출했다. 메일 서버가 없어 인증번호는 `redis-cli`로 넣었다.
  - 증명 없는 가입·재설정 403, 틀린 번호 401(시도 횟수 1), 맞는 번호 200과 토큰 발급(코드 키 삭제, 증명 TTL 약 600초), 같은 번호 재확인 400
  - 가입 토큰으로 재설정 403, 다른 email로 재설정 403, 증명 재사용 403
  - 증명을 갖춘 가입 201, 재설정 200 후 이전 비밀번호 로그인 401·새 비밀번호 로그인 200
  - 6번째 확인 시도 429와 코드 폐기, 쿨다운 키가 있을 때 발송 429, 메일 발송 실패 시 500과 코드·쿨다운 키 정리
- 함께 발견한 기존 제약: `t_user.email`이 `length = 30`이라 31자 이상 이메일 가입은 MySQL에서 503으로 실패했다. #19에서 수정했다.
- 미확인: 실제 메일 발송, 재설정 직후 Refresh Token 삭제의 실제 Redis 확인(단위 테스트만). 이미 발급된 Access Token 무효화(#11), 인가 분리(#7), 메일 발송 남용 제한은 범위 밖이다.

## 이메일 컬럼 길이 (#19, 2026-11-20)

- 범위: `Users.email`과 `DailyDiet.userEmail`의 길이를 30에서 254(전달 가능한 이메일 주소 최대 길이)로 늘렸다. 입력 형식·길이 검증(`@Email`·`@Size`)은 범위 밖이다.
- `EmailColumnLengthTest`(H2 MySQL 모드)는 254자 이메일로 회원과 일일 식단을 저장한다. 엔티티 하나씩 30으로 되돌리면 각각 실패하는 것을 확인하고 원복했다.
- 기존 DB 반영: 30자로 만들어진 로컬 Docker MySQL 8.4 볼륨에서 새 코드로 backend만 재시작하자, 수동 ALTER 없이 두 컬럼이 254로 바뀌었고 unique 인덱스·NOT NULL은 유지됐다. `ddl-auto=update`가 길이 확장을 반영한 것이다.
- 실제 연동: 같은 환경에서 61자 이메일로 증명을 갖춘 가입 201, 로그인 200, 재설정 200, 새 비밀번호 로그인 200.
- 미확인: 운영 DB는 운영 재개 후 첫 배포에서 같은 방식으로 반영되는지 컬럼 길이를 확인해야 한다. 반영되지 않으면 아래 SQL을 실행한다. 긴 이메일로 식단을 저장하는 API 호출은 실제 서버에서 하지 않았다(엔티티 저장은 테스트로 확인).

```sql
ALTER TABLE t_user MODIFY email VARCHAR(254) NOT NULL;
ALTER TABLE t_daily_diet MODIFY user_email VARCHAR(254);
```

## 로그인 필터 공유 상태 제거 (#9, 2026-11-20)

- 범위: `LoginFilter`는 모든 요청이 공유하는 객체인데, 로그인 요청 본문을 필드 `loginRequest`에 저장한 뒤 다시 읽었다. 이를 지역 변수로 바꾸고 `obtainUsername`·`obtainPassword` 재정의를 제거했다. 인증 전 토큰은 `unauthenticated(...)`로 만든다(기존 3인자 생성자는 인증됨 표시로 생성). #9의 이메일 인증번호 부분은 #6에서 해결했다.
- `LoginFilterConcurrencyTest`: 한 필터에 8개 스레드가 각 2,000회 로그인하고, 인증 관리자에 전달된 이메일·비밀번호가 각 요청의 값인지 확인한다. 수정 전 코드에서는 다른 사용자의 이메일로 인증되거나 이메일과 비밀번호가 섞여 실패했고, 수정 후 통과한다.
- `scripts/verify.ps1 -Target Backend` 종료 코드 0. Docker(MySQL 8.4·Redis 7.4.12)에서 가입 201·로그인 200·재설정 후 이전 비밀번호 401·새 비밀번호 200.
- 미확인: 실제 서버에 동시 로그인을 보내는 검증은 하지 않았다(단위 테스트로 확인). 잘못된 JSON 본문이 500이 되는 동작과 실패 메시지를 JSON에 그대로 넣는 부분은 이번 범위 밖으로 두었다(별도 검토 필요).

## 프론트 Bearer 인증 연동 (#4, 2026-11-20)

- 범위: `Frontend/src/api/client.js`를 추가하고 화면의 API 호출을 모두 `apiFetch`로 바꿨다. Access Token은 모듈 변수에만 보관하고, 페이지를 열면 첫 요청 전에 `/api/auth/refresh`로 한 번 복원한다. 401이면 진행 중인 재발급을 공유해 한 번만 재시도하고, 재발급이 실패하면 토큰을 비운 뒤 비로그인 요청으로 다시 보낸다. 로그인·로그아웃 이전에 시작한 재발급 결과가 늦게 도착하면 버린다. 로그인·로그아웃은 `/api/auth/login`·`/api/auth/logout`을 사용하고, 관리자 화면 분기는 Access Token payload의 역할로 한다.
- 서버: `JwtAuthorizationFilter`가 만료 토큰에 401 `ACCESS_TOKEN_EXPIRED`, 잘못된 토큰에 401 `INVALID_ACCESS_TOKEN`을 반환한다(이전에는 예외로 500). Authorization 헤더를 표준 출력에 기록하던 코드를 제거했다(#13 관련).
- 테스트: `client.test.js` 9개(메모리 보관과 저장소 미사용, 복원 1회, 동시 401의 재발급 합치기와 1회 재시도, 재발급 실패 시 정리와 비로그인 재요청, 로그인·로그아웃보다 늦게 끝난 재발급 무시, 로그아웃, 로그인 실패). 리뷰에서 찾은 마지막 3개 경우는 수정 전 코드에서 실패하는 것을 확인했다, `JwtAuthorizationFilterTest` 4개. 필터 테스트는 수정 전 코드에서 만료·잘못된 토큰 2개가 실패하는 것을 확인했다.
- Playwright: 비로그인 화면 검사에 세션 복원(`refresh` 401) fixture를 추가하고, 페이지당 복원 요청이 1회 이하인지 확인한다. 로그인·가입 API를 호출하지 않는다는 기존 검사는 유지했다.
- `scripts/verify.ps1` Frontend·Backend·Browser 종료 코드 0. 프론트 lint 오류 0개(경고 31개), Jest 17개, Chromium 3개.
- 실제 연동(Docker backend·frontend·MySQL 8.4·Redis 7.4.12, 내장 브라우저): 로그인 → `/api/users` 200, 새로고침 → `refresh` 1회 200 후 동시 `/api/users` 5건 200, 저장소에 토큰 없음(`localStorage`에는 기존 `isLoggedIn`만 남음), 로그아웃 → 200·Redis `refresh:{email}` 삭제·재접속 시 비로그인. 관리자 역할 계정은 `/admin`으로 이동하고 관리자 로그아웃도 같은 결과.
- 미확인·범위 밖: Access Token 1시간 만료 후 자동 재발급은 실제 시간 경과로 확인하지 않았다(필터 401과 클라이언트 재시도를 각각 테스트로 확인). 토큰 없는 `/api/users`는 여전히 500이며 접근 권한(#7)에서 다룬다. 여러 탭 동시 재발급 경합(#11), WebSocket 인증(#10)은 범위 밖이다.

## macOS용 스크립트 추가 (2026-11-22)

- 범위: `scripts/`의 PowerShell 스크립트 4개와 같은 동작의 `init-docker-env.sh`, `verify.sh`, `verify-runtime.sh`, `tests/verify-runtime.test.sh`를 추가했다. 기존 `.ps1`은 바꾸지 않았다. Codex Actions에 `darwin` 버튼 5개를 추가하고, compose 오류 메시지·문서·지침·verify-project Skill에 맥 명령을 함께 적었다.
- 환경: macOS 26(arm64), bash 3.2, JDK 21만 설치, Node 26.8.1, npm 11.19.0, Docker Desktop 미실행.
- `bash -n`으로 스크립트 4개의 문법을 확인했다. `tests/verify-runtime.test.sh`는 서비스 누락·unhealthy 두 경우 모두 HTTP 검사 전에 실패해 통과했다. 가짜 docker·curl로 정상 상태를 만들면 `verify-runtime.sh`가 종료 코드 0으로 통과한다.
- `init-docker-env.sh`는 임시 디렉터리에서 실행했다. 세 값이 44자 Base64로 채워지고, 파일 권한은 600이며, 다시 실행하면 기존 파일을 유지한다.
- `verify.sh backend`는 JDK 17이 없어 버전 확인에서 실패했다(종료 코드 1). `verify.sh frontend`는 Node 26이라 버전 확인에서 실패했다(종료 코드 1). `verify.sh runtime`은 Docker 데몬이 꺼져 있어 실패했다. 잘못된 대상은 종료 코드 2로 거부한다.
- 참고: 버전 기준과 별개로 Node 26에서 `npm run lint`(오류 0개, 경고 31개)와 `npm run test:ci`(17개 통과)를 직접 실행해 통과했다. 기준 버전에서의 검증이 아니다.
- Docker(맥): 예제 자리표시값만 있던 루트 `.env`를 지우고 `init-docker-env.sh`로 다시 만들었다. `docker compose up -d --build --wait` 종료 코드 0. 이미지 빌드 중 백엔드 `gradlew test bootJar` 성공, 프론트 lint 오류 0개(경고 31개)·Jest 17개 통과. 이어서 `bash scripts/verify.sh runtime` 종료 코드 0(서비스 4개 healthy, HTTP 200 3건, Redis PONG).
- 미확인: 맥 호스트의 JDK 17·Node 24 환경에서 `verify.sh all`(Playwright 포함)의 전체 통과, Codex 앱의 맥 버튼 표시는 확인하지 않았다.

## API 접근 권한 분리 (#7, 2026-11-22)

- 범위: dev·prod의 `anyRequest().permitAll()`을 공통 규칙 `ApiAccessRules`로 바꿨다. 공개(로그인·재발급·로그아웃, 가입·이메일 인증·비밀번호 재설정·이메일 존재 확인, 음식·식단 선택지·리뷰 요약·이미지 조회, Swagger, `/ws/**`), 관리자(`GET /users/all`·`/payment/all`·`/diet/daily/read/{date}`·`/notification/test`, `DELETE /payment/{id}`, 음식·식단 선택지·이미지 생성·수정·삭제), 그 외 회원(`authenticated`)이다. 거부 응답은 `SecurityErrorHandler`가 ErrorResponse 형식의 401 `AUTHENTICATION_REQUIRED`, 403 `ACCESS_DENIED`로 만든다. 주석 처리돼 있던 이전 경로 규칙은 지금 경로와 달라 삭제했다.
- 테스트: `DevApiAccessControlTest`·`ProdApiAccessControlTest`(공통 `AbstractApiAccessControlTest`, 각 9개)가 실제 SecurityFilterChain과 `/api` 접두사를 거쳐 공개 API 통과, 비로그인 회원·관리자 API 401, 일반 회원의 관리자 API 403, 관리자 통과, 회원 본인 조회 200, 비로그인 `PUT /api/users` 401과 데이터 미변경을 확인한다. 수정 전 코드에서는 dev·prod 각 4개(총 8개)가 실패했다(비로그인 관리자 API 200, 비로그인 회원 API 500, 비로그인 회원 정보 수정 200, 일반 회원 관리자 API 200).
- 맥 JDK 17 컨테이너(`eclipse-temurin:17-jdk-jammy`)에서 `./gradlew test bootJar` 종료 코드 0, 백엔드 테스트 61개 통과.
- 실제 연동(Docker backend 재빌드·MySQL·Redis, 임시 계정 생성 후 삭제): 비로그인 `/api/users`·`/api/notification/all`·`PUT /api/users`·`/api/users/all`·`/api/payment/all` 401 `AUTHENTICATION_REQUIRED`, 비로그인 PUT 후 이름 미변경. 공개 `/api/foods/plans`·`/api/review/summary`·`/api/users/isExist`·`/api-docs`·`/swagger-ui/index.html` 200, 쿠키 없는 `/api/auth/refresh`는 컨트롤러의 401 `REFRESH_TOKEN_NOT_FOUND`. 회원 `/api/users` 200, `/api/users/all`·`/api/payment/all` 403 `ACCESS_DENIED`. 관리자 두 API 200.
- 브라우저(내장 브라우저, Docker frontend): 비로그인 홈은 재발급 1회 401 후 손님 화면으로 표시된다. 관리자 로그인 후 `/admin`에서 `/api/payment/all`·`/api/foods/plans` 200, CORS 사전 요청 200.
- 직접 검토: 관리자 규칙을 공개 규칙보다 앞에 두었는지, `<img>`가 쓰는 이미지 조회와 SockJS 연결이 막히지 않는지, `hasRole("ADMIN")`이 저장된 `ROLE_ADMIN`과 맞는지 확인했다.
- 독립 리뷰(superpowers `requesting-code-review`, 작업 맥락 없이 diff·이슈 기준만 전달): 분류·구조·프론트 호환성은 맞다는 평가와 함께 Critical 1건을 받았다. 관리자 규칙을 `GET`에만 걸어 두면 Spring MVC가 HEAD를 GET 핸들러로 실행하므로 일반 회원이 HEAD로 우회할 수 있었다(`/api/notification/test`는 알림 저장·푸시까지 실행). 테스트로 재현(일반 회원 `HEAD /api/users/all` 200)한 뒤, 경로 전체가 관리자용인 규칙은 메서드 없이 지정해 고쳤다. 리뷰가 지적한 누락 검사(HEAD 우회, 이미지 업로드·수정 403, 잘못된 토큰으로 공개 API 호출 시 401 `INVALID_ACCESS_TOKEN`, 관리자 변경 API 통과)를 추가해 dev·prod 각 11개가 되었다. JDK 17 컨테이너에서 `./gradlew test bootJar` 종료 코드 0, 백엔드 테스트 65개 통과. 수정 후 Docker 백엔드를 다시 빌드해 실제 HEAD 요청을 확인하지는 않았다(MockMvc가 실제 SecurityFilterChain으로 확인).
- 리뷰가 함께 지적했지만 이번 범위 밖으로 둔 것: 공개 API인 `/api/review/summary`가 리뷰 작성자 이메일을 마스킹 없이 반환한다(이전부터 공개였고, 프론트는 화면에서만 가린다). 비로그인 사용자가 회원 이메일을 수집할 수 있으므로 #26에서 다룬다.
- 미확인·범위 밖: 본인 데이터 여부(소유자) 검증은 #8, WebSocket CONNECT 인증은 #10이다. 회원 API는 여전히 요청의 이메일 파라미터로 대상을 고르므로 로그인한 회원이 다른 회원 데이터를 다룰 수 있다(#8). `JwtAuthorizationFilter`의 `WHITELIST`에 지금 쓰지 않는 경로(`/api/users/login` 등)가 남아 있다. 비로그인 화면에서 여러 컴포넌트가 `/api/users`를 각각 호출해 401이 여러 번 기록되는 기존 동작은 바꾸지 않았다. Playwright 브라우저 검사는 실행하지 않았다(프론트 코드 변경 없음).

## 데이터 소유자 검증 (#8, 2026-11-23)

- 범위: 로그인한 회원이 요청에 다른 회원의 이메일이나 데이터 ID를 넣어 조회·변경하지 못하게 했다.
  - 요청 값 대신 Principal(`@AuthenticationPrincipal`)로 대상 회원을 정한다: `PUT /api/users`, `PUT /api/users/password`, `POST /api/diet/daily/read`, `POST /api/diet/weekly/create`(주간·일별·음식 선택의 소유자 모두), `GET /api/diet/weekly/read`, `GET /api/notification/all`, `PATCH /api/notification`, `GET /api/notification`, `POST /api/order`, `GET /api/payment`, `GET /api/review/daily`. 요청에 남아 있는 이메일 값은 무시한다.
  - ID로 접근하는 데이터는 서비스에서 소유자를 확인하고, 남의 데이터와 없는 데이터 모두 404 `RESOURCE_NOT_FOUND`로 답한다(존재 여부를 드러내지 않음): 음식 선택 조회, 알림 읽음, 결제 단건 조회, 하루 리뷰 수정, 주문할 주간 식단, 결제할 주문. 결제는 아임포트 조회 전에 확인한다.
  - API 계약 변경: 주간 식단 조회 경로가 `/api/diet/weekly/read/{userEmail}`에서 `/api/diet/weekly/read`로 바뀌었고 호출부(`WeeklyFoodMenu.jsx`)를 함께 고쳤다. 해당 엔드포인트의 Swagger에 404 응답을 추가했다.
  - 제외: 관리자 경로(#7), WebSocket(#10), 결제 정합성(#12), 공개 API(#26·#28).
- 테스트: `ResourceOwnershipTest` 17개(dev 프로필, 실제 SecurityFilterChain·MockMvc·H2). 회원 A의 토큰으로 B의 이메일·ID를 넣었을 때 B 데이터가 응답에 없고 바뀌지 않는지, A 본인 데이터는 처리되는지 확인한다. 수정 전 코드에서 16개가 실패했다(예: A가 B의 현재 비밀번호로 B의 비밀번호 변경 성공, B의 결제·리뷰 조회·수정 성공, B 이메일로 주문·식단 생성). A가 자기 알림을 읽음 처리하는 1개는 수정 전후 모두 통과한다.
- Windows 로컬 JDK 17: `gradlew test bootJar` 종료 코드 0, 백엔드 테스트 82개 통과. `scripts/verify.ps1` Frontend·Browser 종료 코드 0(lint 오류 0개·경고 31개, Jest 17개, Chromium 3개).
- 독립 리뷰(superpowers `requesting-code-review`, 작업 맥락 없이 diff·이슈 기준만 전달): Critical·Important 없음. 모든 컨트롤러에서 요청 이메일로 대상을 정하는 회원 API가 남지 않았고(관리자 전용 `/api/notification/test` 제외), ID 기반 API의 404 정책이 일관된다는 평가였다. Minor 지적 중 ID 기반 엔드포인트의 Swagger 404 누락은 반영했다.
- 미확인·범위 밖: Docker 실제 서버·브라우저 로그인 흐름으로는 확인하지 않았다(MockMvc가 실제 필터 체인으로 확인). 프론트는 서버가 무시하는 `userEmail`·`purchaser` 값을 여전히 보내고, 요청 DTO의 해당 필드도 Swagger 스키마에 남아 있다. 결제 시 PG 거래(`imp_uid`)와 내부 주문의 대조는 #12에서 다룬다.

## 공개 리뷰 요약의 작성자 이메일 가림 (#26, 2026-11-23)

- 범위: 비로그인 `GET /api/review/summary`, `/api/review/summary/sort`, `/api/review/summary/{foodId}` 응답의 `reviews[].userEmail`을 서버에서 아이디 앞 최대 3글자 + `***`로 바꾸고 도메인을 버린다(아이디가 짧으면 남기는 글자를 줄인다: `abc` → `ab***`, `a` → `***`). 본인 하루 리뷰(`/api/review/daily`)는 Principal 기준이라 그대로 둔다. 프론트(`AllDietPage.jsx`)는 서버 값을 그대로 표시한다.
  - 함께 고친 기존 결함: `getReviewSummaryByFoodId`가 트랜잭션 안에서 orphanRemoval 컬렉션을 교체해 음식별 요약 조회가 500이었다. 같은 필터가 DTO 변환에 있어 교체 코드를 지웠다.
  - 제외: 음식별 요약 조회가 GET인데 201을 반환하는 기존 계약은 바꾸지 않았다.
- 테스트: `ReviewSummaryPrivacyTest` 3개(dev 프로필, 실제 SecurityFilterChain·MockMvc·H2, 비로그인 호출)는 응답에 원래 이메일·도메인이 없고 `rev***`가 있는지 확인한다. 수정 전 코드에서 3개 모두 실패했다(목록 2개는 전체 이메일 노출, 단건은 500). `ReviewEmailMaskTest`는 짧은 아이디·null 처리를 확인한다.
- Windows 로컬 JDK 17: `gradlew test bootJar` 종료 코드 0, 백엔드 테스트 86개 통과. `scripts/verify.ps1 -Target Frontend` 종료 코드 0(lint 오류 0개·경고 31개, Jest 17개, 빌드 성공).
- 독립 리뷰(superpowers `requesting-code-review`, diff·이슈 기준만 전달): Critical·Important 없음. 공개 경로 중 리뷰 작성자를 내보내는 곳은 요약 API뿐이고, 가림은 DTO에만 적용되어 엔티티를 바꾸지 않는다는 평가였다. Minor: 4글자 아이디는 3글자가 남는 등 가림 강도가 아이디 길이에 따라 다르다(현재 정책으로 유지).
- 미확인·범위 밖: Docker 실제 서버·브라우저 화면은 확인하지 않았다. 주간 식단 생성 때 미작성 리뷰를 평점 1.0으로 저장해 공개 요약의 평균·목록에 섞이는 기존 문제(`ReviewServiceImpl.createWeeklyDietReviews`)는 별도 이슈로 다룬다.

## 알림 WebSocket 인증과 구독 권한 (#10, 2026-11-23)

- 범위: 알림 WebSocket(`/ws/notification`, SockJS+STOMP)이 클라이언트가 보낸 `userEmail`(연결 주소·CONNECT 헤더)로 사용자를 정해, 이메일만 바꾸면 다른 회원의 알림을 받을 수 있던 문제를 막았다.
  - 서버: `CustomChannelInterceptor`가 CONNECT·STOMP 프레임의 `Authorization: Bearer` Access Token을 `JWTUtil`로 검증하고 토큰의 이메일로 Principal을 정한다. 토큰이 없거나 만료·위조됐거나 `role`이 없는 Refresh Token이면 STOMP ERROR 후 연결을 끊는다. 구독은 `/user/queue/**`만 허용하고 클라이언트 SEND는 모두 거부한다(서버에 SEND를 받는 핸들러가 없다). 이메일로 Principal을 만들던 `CustomHandshakeHandler`·`CustomHandshakeInterceptor`를 지웠고, 연결·해제 로그에서 이메일을 뺐다. 허용 Origin에 `https://nimn.store`를 추가했다.
  - 프론트: `client.js`의 `authorizeNotificationSocket`을 stompjs `beforeConnect`로 써서 연결·재연결마다 CONNECT 헤더에 Access Token을 넣는다. 만료 30초 전이면 공통 재발급을 거치고, 세션이 없으면 연결을 멈춘다. 세 화면(`MainPage`·`Notification`·`Survey`)에서 연결 주소·헤더의 이메일을 없앴고, `webSocketFactory`가 재연결마다 새 SockJS를 만들게 했다(기존에는 닫힌 소켓을 재사용해 재연결되지 않았다). `Survey`의 쓰이지 않던 `/topic/notification/{email}` 구독을 지웠다. `Notification`·`Survey`의 stompjs `debug` 콘솔 로그가 CONNECT 프레임 헤더를 그대로 찍어 Access Token이 브라우저 콘솔에 남는 것을 실제 브라우저에서 확인해 지웠다. 2026-11-02 기록의 "WebSocket 사용자 이메일 인코딩" 테스트는 연결 주소에 이메일을 넣지 않는 것으로 바뀌었다.
  - 제외: 토큰 용도 값과 HTTP 필터 쪽 용도 검증(#13), Refresh 교체 경합(#11), 재시작 후 알림 누락(#14), MainPage가 localhost에서만 WebSocket을 쓰는 기존 동작, 연결 뒤 Access Token이 만료돼도 열린 연결이 유지되는 동작.
- 테스트: `NotificationWebSocketAuthTest` 11개(dev 프로필, 실제 포트·SockJS STOMP 클라이언트·H2). 정상 토큰 연결과 본인 알림 수신, A의 토큰에 B 이메일을 붙인 사칭(B 알림 미수신·A로 연결), 무토큰·만료·위조·Refresh Token CONNECT 거부, 토큰 없는 `STOMP` 명령 거부, `/topic` 구독 거부, 다른 회원 큐로의 SEND 거부, `https://nimn.store` 허용·미등록 Origin 거부를 확인한다. 수정 전 코드에서 10개가 실패했다(미등록 Origin 거부 1개는 수정 전후 모두 통과). `STOMP` 명령 테스트는 독립 리뷰 지적으로 추가했으며 수정 전 토큰 없이 `CONNECTED`를 받는 것을 확인했다. 프론트 `client.test.js`에 3개를 추가했고, 재발급·연결 중단 코드를 일부러 망가뜨려 두 테스트가 실패하는 것을 확인했다.
- macOS JDK 17 컨테이너(`eclipse-temurin:17-jdk-jammy`): `gradlew test bootJar` 종료 코드 0, 백엔드 테스트 97개 통과. macOS Node 24.14.1·npm 11.11.0: `bash scripts/verify.sh frontend` 종료 코드 0(lint 오류 0개·경고 30개, Jest 20개, 빌드 성공, debug 로그 삭제 후 재실행).
- 독립 리뷰(superpowers `requesting-code-review`, diff·이슈 기준만 전달): Critical 없음. Spring 6.2 `StompSubProtocolHandler` 소스로 CONNECT의 `setUser` 반영과 ERROR 후 연결 종료를 확인했다는 평가였다. 반영: `STOMP` 명령도 CONNECT처럼 인증(Minor), 구독 대기를 `sleep`에서 확인용 메시지 도착 대기로 변경(Minor, simple broker는 SUBSCRIBE에 RECEIPT를 보내지 않는다), 이 기록 추가(Important). 남긴 것: 토큰을 세 번 파싱하는 것(#13에서 정리), 클라이언트 SEND마다 Spring이 ERROR 로그를 남기는 것, 만료 전인데 서버가 거부하는 토큰(키 교체 등)이면 stompjs가 5초마다 재연결을 반복하는 것.
- Docker 실제 확인(macOS, `docker compose up -d --build backend frontend`로 현재 소스 재빌드, 실행 JAR에 삭제한 Handshake 클래스가 없는 것을 확인): DB에 임시 회원 A·B·관리자를 넣고 로그인해 토큰을 받았다. 프론트와 같은 SockJS+stompjs 스크립트로 A 토큰에 B 이메일을 붙여 연결하면 A로 연결되어 관리자 테스트 알림 중 A 것만 받았고, `/topic` 구독·토큰 없는 연결·위조 토큰은 STOMP ERROR로 끊겼다. 내장 브라우저에서 A로 로그인해 알림 화면을 열면 CONNECTED의 `user-name`이 A였고, A에게 보낸 알림만 새로고침 없이 목록에 추가됐다. 확인 후 임시 회원·알림·Refresh 키를 지웠다.
  - 환경 주의: 화면을 `localhost:3000`으로 열면 API(`127.0.0.1:8080`)와 사이트가 달라 Refresh 쿠키가 전송되지 않아 새로고침 후 로그아웃된다(기존 동작, 쿠키 정책은 #13). 이때 알림 화면은 세션이 없어 WebSocket 연결을 시도하지 않는다. 확인은 `127.0.0.1:3000`으로 했다.
- 미확인·범위 밖: 운영 nimn.store HTTPS 연결은 확인하지 않았다. SockJS의 HTTP 전송 방식(xhr-streaming 등)의 Origin·인증은 같은 핸들러를 거치지만 테스트는 WebSocket 전송으로만 했다.
- CodeRabbit 리뷰(PR #32) 반영: 메인 화면이 `connected`일 때만 연결을 정리해 토큰을 기다리는 중에 떠나면 뒤늦게 연결이 열리던 문제를 고쳤다. 재발급이 일시 장애(5xx·네트워크)로 실패하면 연결을 멈추지 않고 기다렸다가 다시 시도하고, 로그인 세션이 없을 때(401 등)만 멈추도록 `authorizeNotificationSocket`을 바꿨다(`client.test.js`에 2개 추가, 일시 장애 재시도 테스트는 수정 전 실패). 백엔드 테스트는 인증 거부를 STOMP ERROR 프레임의 문구로 확인하도록 강화했다(서버 거부 문구를 바꾸면 4개가 실패하는 것을 확인). 구독 확인용 메시지는 구독마다 다른 표식을 달아 늦게 도착해도 알림으로 오인하지 않게 했다. 허용 Origin 목록을 한 곳에 모으자는 제안은 기존부터 네 설정 파일에 중복된 것이고 CORS·보안 설정 리팩터링이라 이번 범위에서 제외했다. 반영 후 JDK 17 컨테이너 `gradlew test bootJar` 종료 코드 0(백엔드 테스트 97개), `bash scripts/verify.sh frontend` 종료 코드 0(lint 오류 0개·경고 30개, Jest 22개, 빌드 성공).

## JWT 용도 구분과 Refresh 쿠키 정책 (#13, 2026-12-07)

- 범위: Access·Refresh 토큰이 같은 키로 서명되고 용도 구분이 없어, Refresh Token(7일)을 Bearer로 보내면 API 인증을 통과하던 문제를 막았다. 필터가 Redis를 보지 않아 로그아웃·교체된 예전 Refresh Token도 7일간 API에 쓰일 수 있었다.
  - `JWTUtil`: 토큰에 `category`(`access`·`refresh`)를 넣고, `parse(token, 용도)`가 한 번의 파싱으로 서명·만료·용도(+이메일, Access는 역할)를 확인한다. 실패는 원인·토큰 원문 없이 `InvalidTokenException(만료 여부)`로 던진다. 다른 용도·용도 없는 토큰은 만료돼도 invalid로 본다. `isExpired`·`getUsername`·`getRole`을 지웠다.
  - `JwtAuthorizationFilter`·`CustomChannelInterceptor`는 Access만, 재발급·로그아웃(`AuthServiceImpl`)은 Refresh만 받는다. 재발급(`/api/auth/refresh`)은 깨진 Refresh 쿠키에 500 대신 401 `INVALID_REFRESH_TOKEN`으로 답한다. 로그아웃(`/api/auth/logout`)은 깨졌거나 Access Token인 쿠키여도 200으로 쿠키를 지우되 Redis 세션은 건드리지 않는다(예전에는 Access Token 쿠키로도 세션을 지웠다). 필터의 낡은 `WHITELIST`를 지우고 Authorization 헤더가 있을 때만 검증한다(공개 여부는 `ApiAccessRules`).
  - Refresh 쿠키는 `RefreshTokenCookie`에서만 `ResponseCookie`로 만든다: HttpOnly·`Path=/`·`SameSite=Strict`·Domain 없음, 발급 7일·삭제 0. `Secure`는 기본 켜짐이고 `application-dev.properties`에서만 끈다. 운영은 프론트와 API가 같은 `https://nimn.store`라 Strict로도 복원·재발급이 동작한다. CSRF 토큰은 계속 쓰지 않고, 쿠키를 쓰는 재발급·로그아웃은 SameSite=Strict와 CORS Origin 검사(허용 목록 밖 Origin은 403)로 막는다.
  - 배포 영향: 배포 전에 발급된 토큰(용도 값 없음)은 거부되어 사용자가 한 번 다시 로그인해야 한다. 운영 중단 중이라 호환 처리는 넣지 않았다.
  - 제외: Refresh 교체의 원자성·동시성(#11), Access Token 즉시 무효화, `localhost:3000` 교차 사이트 로컬 구성, CORS 허용 목록 통합·`http://nimn.store` 제거.
- 테스트: `AbstractTokenPolicyTest`를 dev·prod(`DevTokenPolicyTest`·`ProdTokenPolicyTest`)에서 각각 10개씩 실행한다(실제 SecurityFilterChain·MockMvc·H2, `RefreshTokenService` 대체). 수정 전 코드에서 프로필마다 6개가 실패했다: Refresh Token Bearer 200, 깨진 쿠키 500, Access Token 쿠키로 재발급하면 Redis 세션 삭제, 로그인·재발급·로그아웃 쿠키에 SameSite 없음. 미등록 Origin 403과 잘못된 토큰 401·로그 미기록 2개는 수정 전후 모두 통과하는 고정 검사다. 독립 리뷰 지적으로 로그아웃에 Access Token 쿠키, 예전 형식 Refresh Token 재발급 검사 2개를 추가했고, Refresh 용도 검사를 일부러 빼면 3개가 실패하는 것을 확인했다. `JwtAuthorizationFilterTest`에 용도 값 없는 예전 Access Token 거부를 추가했다. 기존 WebSocket 테스트의 Refresh Token CONNECT 거부도 계속 통과한다.
- macOS JDK 17 컨테이너(`eclipse-temurin:17-jdk-jammy`): `gradlew test bootJar` 종료 코드 0, 백엔드 테스트 118개 통과. 프론트 코드는 바꾸지 않았다.
- Docker 실제 확인(dev, `docker compose up -d --build backend frontend`로 현재 소스 재빌드, 실행 JAR에 `RefreshTokenCookie`·`application-dev.properties` 포함 확인): 로그인·재발급 `Set-Cookie`는 `Path=/; Max-Age=604800; HttpOnly; SameSite=Strict`이고 Secure가 없다. Refresh Token Bearer 401 `INVALID_ACCESS_TOKEN`, Access Token 쿠키 재발급 401 `INVALID_REFRESH_TOKEN`, 깨진 쿠키 401, `Origin: https://evil.example` 재발급 403, 백엔드 로그에 토큰 원문 없음. 내장 브라우저(`127.0.0.1:3000`)에서 임시 회원으로 로그인 → 전체 새로고침 후 재발급 200으로 마이페이지 복원 → 로그아웃 → 재발급이 `REFRESH_TOKEN_NOT_FOUND`(쿠키 삭제)이고 Redis 키가 사라진 것을 확인했다. 확인 후 임시 회원을 지웠다. 이 실제 확인은 독립 리뷰 반영(클레임 검사를 try 안으로 이동, 테스트 추가) 전에 했다.
- 독립 리뷰(superpowers `requesting-code-review`, diff·이슈 기준만 전달): Critical 없음. jjwt 0.11.5가 서명을 만료보다 먼저 검증해 `ExpiredJwtException`의 category를 믿을 수 있고, `alg: none`·다른 키·깨진 토큰이 모두 401이 되며, prod에서 Secure가 켜지는 경로와 CSRF 판단이 타당하다는 평가였다. 반영: 로그아웃·예전 형식 Refresh 테스트 추가(Important), 클레임 타입 불일치가 500이 되지 않도록 검사를 try 안으로 이동, 필터 주석 보완, 들여쓰기(Minor). 남긴 것: 공개 API라도 만료·잘못된 Bearer 헤더가 붙으면 401이다. 프론트 `apiFetch`는 재발급 후 다시 보내지만, 재발급이 일시 장애(5xx·네트워크)로 실패하면 기존 동작대로 Access Token을 비우고 비로그인으로 보낸다. 이후 회원 API는 토큰 없이 401을 받아도 재발급을 다시 시도하지 않아 새로고침 전까지 로그아웃처럼 보인다. 이 실패는 원래 회원 API에서도 생기지만, 예전 `WHITELIST`에 있던 공개 API(`/api/users/isExist`·`/api/email/*`·`/api/users/signup`, 가입·계정 찾기 화면)에서도 생길 수 있게 됐다. 일시 장애 때 토큰을 유지할지는 별도로 정한다(CodeRabbit 지적), PG 모바일 결제 복귀처럼 외부 사이트에서 돌아오는 경로는 운영 재개 때 수동 확인 권장.
- 미확인·범위 밖: 운영 HTTPS에서 `Secure`가 붙은 실제 응답은 prod 프로필 테스트로만 확인했다.

## Refresh Token 교체의 원자성과 세션별 무효화 (#11, 2026-12-07)

- 수정 전 실제 서버(Docker)에서 재현한 문제: Redis에 회원당 키 하나(`refresh:{email}`)에 토큰 원문을 두고 조회·비교·삭제·저장을 따로 호출했다. 같은 계정으로 기기 2대가 로그인하면 두 번째 로그인이 덮어써 기기1 재발급이 401이 되고, 그 "재사용" 판정으로 기기2도 401이 됐다. 토큰에 고유 ID가 없고 발급 시각이 초 단위라 같은 초에 교체한 전후 토큰이 글자까지 같았고, 이 우연이 동시 재발급 경합을 가렸다. 1초 넘게 늦게 도착한 예전 쿠키(다른 탭)는 세션 전체를 지웠다.
- 범위·정책: 로그인마다 세션(`sid`)을 따로 만들어 여러 기기를 허용한다. Refresh Token에 `sid`와 토큰마다 새 `jti`를 넣고(Access Token에도 `jti`), Redis `refresh:{email}:{sid}`에 현재 jti만 저장한다(직전 jti `refresh-prev:{email}:{sid}`, 세션 목록 `refresh-sessions:{email}`). 재발급·로그아웃·전체 무효화는 Lua 스크립트로 원자적으로 처리한다.
  - 재발급: 현재 jti면 교체. 방금 교체된 직전 jti(유예 `nimn.auth.refresh.grace-seconds`, 기본 10초, 1 미만이면 기동 실패)면 세션을 두고 401 `REFRESH_TOKEN_ROTATED`(새 ErrorCode). 더 오래된 jti는 재사용으로 보고 그 세션만 삭제해 401 `INVALID_REFRESH_TOKEN`. sid·jti 없는 예전 Refresh Token은 거부(재로그인 필요).
  - 로그아웃은 현재 또는 유예 안의 직전 jti일 때 그 세션만 지운다(다른 탭이 방금 재발급해도 로그아웃이 남지 않게). 비밀번호 재설정은 세션 목록으로 모든 세션을 지운다.
  - 프론트 `client.js`: 재발급·로그아웃을 Web Locks(`nimn-auth-refresh`)로 탭끼리 한 번에 하나씩 보내고, `REFRESH_TOKEN_ROTATED`면 300ms 뒤 최신 쿠키로 한 번 더 보낸다. 재발급 요청은 10초 시간 제한이 있다. 일시 장애(5xx·네트워크·재시도 후에도 ROTATED)면 Access Token을 지우지 않고(#13 CodeRabbit 지적), 첫 복원이 일시 장애로 끝나면 다음 요청에서 다시 복원한다.
  - Swagger 재발급 401 설명에 `REFRESH_TOKEN_ROTATED`·`INVALID_REFRESH_TOKEN`·`REFRESH_TOKEN_NOT_FOUND`의 차이를 적었다.
  - 제외·한계: 로그인 중 비밀번호 변경 때 다른 세션 끊기, Access Token 즉시 무효화, 세션 목록 화면·최대 세션 수, Redis Cluster 키 슬롯. 유예는 직전 한 세대만 기억하고, 자연 만료된 sid는 세션 목록 TTL이 지나야 빠진다. 비밀번호 재설정은 트랜잭션 커밋 전에 세션을 지워, 그 사이 밀리초 단위 창구에 예전 비밀번호로 만든 세션이 남을 수 있다.
- 테스트: `RefreshTokenRotationTest` 8개(Testcontainers `redis:7-alpine` 실제 Redis, 실제 SecurityFilterChain·MockMvc·H2). 수정 전 코드에서 7개 실패(같은 초 동일 토큰, 기기 2대, 직전 토큰 유예, 유예 뒤 재사용 시 그 세션만 끊김, 동시 8건 중 1건만 교체, 로그아웃 범위 2개), 비밀번호 재설정 전체 무효화 1개는 수정 전후 모두 통과. Lua의 유예 분기를 일부러 빼면 동시·직전 토큰 테스트 2개가 실패했다. 독립 리뷰 지적으로 로그아웃 테스트를 "유예 안의 직전 토큰으로도 세션이 끝난다"로 바꾸고(바꾼 테스트는 수정 전 실패 확인) 유예를 테스트에서 3초로 늘렸다. 동시성 테스트는 동시 요청이 세션을 끊지 않는지를 확인하며, 원자성 자체는 비교·교체를 Lua 스크립트 하나로 실행하는 구조로 보장한다. `AuthServiceImplTest`·`AbstractTokenPolicyTest`·`UserServiceImplTest`를 새 저장소 API에 맞췄다. 프론트 `client.test.js`에 4개 추가(ROTATED 재시도, 일시 장애 토큰 유지, Web Locks 사용, 일시 장애 후 복원 재시도). 앞의 3개는 develop의 `client.js`에서 실패, 마지막 1개는 해당 줄을 빼면 실패하는 것을 확인했다.
- 테스트 환경: 새 테스트 의존성 `org.testcontainers:junit-jupiter`(버전은 Spring Boot 관리). Docker가 없으면 이 테스트만 건너뛰고(백엔드 Docker 이미지 빌드 안의 `gradlew test`가 이 경우로, 처음에 이미지 빌드가 실패해 발견했다), CI는 `NIMN_REQUIRE_DOCKER_TESTS=true`라 Docker가 없으면 실패한다. Docker 없이 이 값을 켜고 `--rerun`으로 실행해 실패하는 것을 확인했다(Gradle은 환경변수를 입력으로 보지 않아 `--rerun` 없이는 이전 결과를 재사용했다).
- macOS JDK 17 컨테이너(Docker 소켓 연결, `NIMN_REQUIRE_DOCKER_TESTS=true`): `gradlew test bootJar --rerun` 종료 코드 0, 백엔드 테스트 127개 통과·건너뜀 0. Node 24.14.1: `bash scripts/verify.sh frontend` 종료 코드 0(lint 오류 0개·경고 30개, Jest 26개, 빌드 성공).
- Docker 실제 확인(dev, 현재 소스로 이미지 재빌드, 실행 JAR에 새 저장소 코드 확인): 같은 초 교체 토큰이 서로 다름, 기기 2대 모두 재발급 200, 같은 쿠키 동시 8건 → 200 1건·401 7건, 교체 직후 예전 쿠키 → 401 `REFRESH_TOKEN_ROTATED`이고 새 쿠키는 200, 11초 뒤 예전 쿠키 → 그 세션 401·다른 기기 200. 내장 브라우저(`127.0.0.1:3000`)에서 로그인 후 탭 3개를 거의 동시에 새로고침해도 모두 로그인 유지(각 탭의 재발급 모두 200, Redis 세션 1개). 확인 후 임시 회원·Redis 키를 지웠다. 이 실제 확인은 독립 리뷰 반영(로그아웃 직전 토큰 허용, 교체 시 세션 목록 재등록, 프론트 재시도 대기·시간 제한·복원 재시도) 전에 했으며, 반영분은 실제 Redis 테스트와 Jest로 확인했다.
- 독립 리뷰(superpowers `requesting-code-review`, diff·이슈 기준만 전달): Critical 없음. Lua의 `GET` 없는 키(false) 비교, 세션 목록 TTL, 유예가 새 토큰을 주지 않아 탈취 이득이 없다는 점을 확인받았다. 반영: 다른 탭 재발급과 겹친 로그아웃이 세션을 남기는 문제(Important), 유예 0 이하 기동 차단, 교체 때 세션 목록 재등록, ROTATED 재시도 전 대기, 재발급 10초 제한, 일시 장애 후 복원 재시도, 테스트 유예 여유·응답 확인·주석, Swagger 401 설명, 문서. 남긴 것(위 한계에 기록): 직전 한 세대만 유예, 만료 sid 누적, 커밋 전 세션 폐기.
- 미확인·범위 밖: 운영 HTTPS·Redis에서의 동작, Web Locks가 없는 브라우저(비보안 HTTP 등)에서 탭 3개 이상이 경합하는 경우.
- CodeRabbit 리뷰(PR #35, 수동 요청) 반영: 로그아웃 요청이 응답을 기다리는 동안 탭 간 잠금을 무기한 잡던 문제(Major)를 재발급과 같은 10초 시간 제한으로 막았다(`client.test.js`에 1개 추가, 수정 전 실패 확인). 연속 교체 테스트를 토큰 문자열 비교에서 "세 토큰의 jti는 모두 다르고 sid는 같다"로 강화했다(Nitpick, 교체 때 jti를 재사용하도록 일부러 바꾸면 실패 확인). 반영 후 JDK 17 컨테이너 `gradlew test bootJar --rerun` 종료 코드 0(백엔드 127개, 건너뜀 0), `bash scripts/verify.sh frontend` 종료 코드 0(lint 오류 0개, Jest 27개, 빌드 성공).

## 결제의 주문 연결·중복 요청·부분 실패 정합성 (#12, 2026-12-08)

- 범위: PG(아임포트) 결제와 내부 주문·결제 기록이 어긋나던 문제를 고쳤다.
  - 수정 전 문제:
    - PG 주문번호(`merchant_uid`)를 대조하지 않아, 금액이 같은 다른 주문의 결제로 내 주문을 결제 완료 처리할 수 있었다.
    - 같은 결제가 동시에 오면 500이 났다. 다른 결제번호(이중 결제)나 취소된 주문의 결제도 그대로 반영됐다.
    - 금액이 다르면 PG 환불 뒤 예외로 DB 주문 취소가 롤백됐다.
    - 리뷰 생성이 실패하면 공유 트랜잭션이 롤백돼 PG 결제만 남았다(500).
    - 모바일 `m_redirect_url` 복귀는 서버 검증을 하지 않았다.
  - `PaymentServiceImpl`(트랜잭션 없음):
    - 처리 순서는 소유자 확인 → 같은 `uid` 기록 조회 → PG 조회 → `merchant_uid`·상태·금액·통화(KRW) 대조다. 같은 `uid` 기록이 있으면 PG를 부르지 않고 그 결과를 돌려준다.
    - DB 반영은 `PaymentRecordService`의 짧은 트랜잭션으로 한다. `OrderRepository.changeStatus`가 PENDING일 때만 바꾸는 조건부 UPDATE를 하고, 결제를 기록한다.
    - 리뷰 생성은 결제 커밋 뒤 별도 트랜잭션에서 한다. 실패하면 로그만 남기고 결제는 유지한다.
  - 정책:
    - `merchant_uid`가 다르면 400 `PAYMENT_VERIFICATION_FAILED`로 답하고 환불하지 않는다(남의 결제일 수 있음).
    - 금액·통화가 다르거나, 이미 결제·취소된 주문의 결제(이중 결제)는 PG에서 환불하고 `REFUND_{uid}` 기록을 남긴 뒤 409 `PAYMENT_REFUNDED`로 답한다. 이 경우 결제 대기 주문은 취소한다.
    - 환불이 실패하면 PG 상태를 다시 조회해 이미 취소됐는지 확인한다. 그래도 실패면 `REFUND_REQUIRED`로 기록하고 502로 답한다.
    - PG 조회가 실패하면 502 `PAYMENT_GATEWAY_ERROR`로 답하고 주문은 그대로 둔다. PG 404면 400으로 답한다.
    - DB 기록이 실패하면 500 `PAYMENT_RECORD_FAILED`로 답하고, 수동 대조용 로그를 남긴다.
  - `Payment`에 `order_id`·`status`(PAID·REFUNDED·REFUND_REQUIRED)와 유일 제약 `uk_payment_uid`를 추가했다. 상태 값이 없는 기존 기록은 PAID로 읽는다.
  - 결제 목록:
    - 회원 결제 목록에는 PAID만 보인다.
    - 관리자 목록에는 모든 기록이 상태와 함께 나오고, 화면 금액 옆에 상태를 표시한다.
  - `Order.pay/cancel`과 `OrderService.payOrder/cancelOrder`를 지웠다.
  - 프론트:
    - PC 결제창 콜백과 모바일 복귀가 모두 `DietPaymentComplete`의 주소(`imp_uid`·`merchant_uid`)로 들어온다. 이 화면이 `api/payment.js`의 `verifyPayment`로 서버 확인을 요청한다.
    - 일시 실패(PG 조회·DB 기록·네트워크)면 "새로 결제하지 말고 결제 다시 확인" 버튼을 보여준다. 결제가 확인된 뒤에만 식단 임시 데이터를 지운다.
  - 마이그레이션: `docs/development.md`에 중복 점검 → 기존 기록 채우기 → 유일 제약 순서를 적었다.
  - 제외: 웹훅, 자동 재시도 스케줄러, 관리자 환불 화면, 빈 리뷰 평점(#31), 요청 본문이 없을 때 500(전역 예외 처리 범위).
- 테스트:
  - `PaymentConsistencyTest` 21개(실제 SecurityFilterChain·MockMvc·H2, 아임포트 클라이언트는 Mockito 대체)
    - 최초 14개는 develop 코드에서 13개가 실패했다. 정상 결제 1개만 통과했다.
    - 실패한 경우는 다른 주문 결제 연결, 동시 8건 중 7건 500, 이중 결제·취소 주문 결제 반영, 금액 불일치 500, 리뷰 실패 500, PG 타임아웃 500 등이다.
    - 독립 리뷰 뒤 5개를 추가했다: PG 환불 성공 + DB 기록 실패, 결제 기록 실패 후 같은 요청 재시도, 이미 취소된 결제의 환불 거절, 다른 주문의 기록된 결제번호, 기존 기록(상태 없음).
    - CodeRabbit 리뷰 반영으로 2개를 추가했다: 환불 필요 기록 뒤 다른 요청의 환불 성공, 결제 기록을 지운 뒤 재확인. 반영 전 코드(9af7a83)에서 둘 다 실패했다(환불 필요로 남음, 201 대신 502).
  - 프론트 `DietPaymentComplete.test.js` 7개
    - 최초 4개 중 3개(모바일 서버 확인, 환불 안내, 실패 복귀)는 develop 코드에서 실패했다.
    - 리뷰 반영으로 "다시 확인" 2개를 추가했다.
    - CodeRabbit 리뷰 반영으로 2개를 추가했다: 성공 응답 본문을 받지 못하면 다시 확인 버튼, 다른 탭에서 바뀐 식단 임시 데이터 유지. 반영 전 코드에서 둘 다 실패했다.
- macOS JDK 17 컨테이너(Docker 소켓 연결, `NIMN_REQUIRE_DOCKER_TESTS=true`): `gradlew test bootJar --rerun` 종료 코드 0, 백엔드 테스트 148개 통과·건너뜀 0.
- Node 24.14.1: `bash scripts/verify.sh frontend` 종료 코드 0(lint 오류 0개·경고 30개, Jest 34개, 빌드 성공). CodeRabbit 리뷰 반영 뒤 다시 실행한 결과다.
- Docker 실제 확인(dev, 현재 소스로 이미지 재빌드):
  - 스키마:
    - 기존 `t_payment`에 `order_id`·`status enum` 열이 추가됐다.
    - 열 단위 `unique=true`로는 `ddl-auto=update`가 기존 테이블에 제약을 만들지 않았다. 이름 붙인 `@UniqueConstraint`로 바꾸자 `uk_payment_uid`가 생겼다.
    - 같은 uid가 두 건 있으면 제약이 로그 없이 빠졌다.
    - 문서의 마이그레이션 SQL을 그대로 실행해 중복 정리 → 기존 기록 채우기 → 제약 추가를 확인했다. 제약이 생긴 뒤에는 중복 uid INSERT가 거부됐다.
  - 임시 회원으로 PG를 부르지 않는 경로를 확인했다:
    - 기록된 결제 재요청 201
    - `REFUND_REQUIRED` 기록 재요청 502
    - 다른 주문의 결제번호 400
    - 다른 회원 404
    - 결제번호 없음 400
    - 회원 목록에는 PAID만, 관리자 목록에는 상태 포함
  - 내장 브라우저(`127.0.0.1:3000`): 모바일 복귀 주소로 결제 완료(서버 확인 1회), 환불 필요 안내, 결제 실패 복귀(서버 확인 없음)를 확인했다.
  - 확인 후 임시 회원·주문·결제·Redis 키를 지웠다.
  - 이 실제 확인은 독립 리뷰 반영(DB 기록 실패 처리, 환불 재확인, PC 콜백의 확인 화면 이동, 다시 확인 버튼) 전에 했다. 반영분은 테스트로 확인했다.
- 독립 리뷰(superpowers `requesting-code-review`):
  - Critical 없음. 조건부 UPDATE가 InnoDB REPEATABLE READ에서도 최신 커밋을 읽어 안전하고, 남의 결제를 연결하지 않는 순서가 맞다는 평가였다.
  - 반영:
    - PG 환불 성공 + DB 기록 실패가 흔적 없이 사라지던 문제(Important): 로그·`PAYMENT_RECORD_FAILED`·테스트를 추가했다.
    - PC에서 확인이 일시 실패하면 안내 문구가 새 주문 결제를 유도하던 문제(Important): 확인 화면으로 보내고 "다시 확인" 버튼을 넣었다.
    - Minor: 동시 환불 경합의 오탐(PG 재조회), 결제 기록 merge 덮어쓰기 방지, 테스트 보강, 삭제 API 주의 문구, 운영 문서.
  - 남긴 것:
    - 요청 본문이 없으면 500이다.
- CodeRabbit 리뷰(PR #36) 4건 반영:
  - 같은 결제의 두 확인 요청 중 한쪽 환불이 실패해 `REFUND_REQUIRED`를 먼저 기록하고 다른 쪽 환불이 성공하면, 기존 기록을 `REFUNDED`로 올린다. `REFUNDED`는 되돌리지 않는다.
  - 결제 완료 주문의 정상 결제 기록(`PAY_{주문ID}`)이 지워진 뒤 같은 결제를 다시 확인하면 환불하지 않고 기록을 되살린다(경고 로그). 독립 리뷰 때 남겼던 한계를 해소했다.
  - 프론트: 성공 응답 본문을 읽지 못하면 재확인 가능한 오류로 본다. 식단 임시 데이터는 확인 화면에 들어올 때와 값이 같은 항목만 지운다.
  - 반영분은 테스트로만 확인했고 Docker 실제 확인은 다시 하지 않았다.
- 미확인·범위 밖: 실제 PG 결제·환불 호출(테스트 PG 포함), 모바일 기기의 실제 m_redirect 복귀, 운영 MySQL 마이그레이션.

## 주소 검색 스크립트 도메인 변경 (#37, 2026-12-09)

- 문제: 주소 검색 창에 "종료 예정인 t1.daumcdn.net 주소로 우편번호 서비스를 불러오고 있다, 2026-12-20까지 t1.kakaocdn.net으로 변경, 미변경 시 2027년부터 이용 불가"라는 안내가 나왔다. `react-daum-postcode` 3.1.3의 기본 스크립트 주소가 `t1.daumcdn.net`이었다(3.2.0도 같음).
- 범위: `react-daum-postcode`를 4.0.0으로 올렸다(`package.json`·lockfile의 이 항목만 변경). 4.0.0의 기본 주소는 `https://t1.kakaocdn.net/mapjsapi/bundle/postcode/prod/postcode.v2.js`로, 카카오 공식 가이드의 예제와 같다. 4.0.0은 컴포넌트 이름이 `KakaoPostcodeEmbed`로 바뀌었지만 기본 export가 유지돼 `Signup.jsx`·`UserInfoUpdate.jsx`의 코드는 바꾸지 않았다.
- 검증:
  - Node 24.14.1: `bash scripts/verify.sh frontend` 종료 코드 0(lint 오류 0개·경고 30개, Jest 34개, 빌드 성공). 빌드 결과물에 `daumcdn`이 없고 `t1.kakaocdn.net`이 들어 있다.
  - Docker 프론트를 다시 빌드해 내장 브라우저(`127.0.0.1:3000`)에서 확인했다.
    - 회원가입: 로컬 메일함으로 이메일 인증 후 주소 찾기 → 스크립트가 `t1.kakaocdn.net`에서 로드되고 안내 문구가 없었다. "판교역로 166" 검색·선택 시 우편번호 13529와 도로명 주소가 채워졌다. 가입 완료까지 진행했다.
    - 회원정보 수정: 그 임시 회원으로 로그인해 주소 찾기 → "백현동 532" 검색·선택 시 우편번호와 도로명 주소가 채워졌다.
  - 확인 후 임시 회원, 테스트 메일, Redis 인증 키를 지우고 로그아웃했다.
- 미확인: 운영 사이트 반영. 배포가 멈춘 상태라 머지만으로는 운영에 반영되지 않는다. 운영 재개 시 배포 후 주소 검색 창에 안내 문구가 없는지 확인해야 한다.

## Docker 로컬 메일함(Mailpit) 추가 (#38, 2026-12-09)

- 문제: Docker 구성은 실제 메일을 보내지 않도록 백엔드 메일 서버를 컨테이너 안 `127.0.0.1:1025`로 두었지만, 그 주소에 받는 서버가 없었다. 그래서 회원가입·비밀번호 재설정의 인증번호 발송이 500 `INTERNAL_SERVER_ERROR`로 실패했고, 로컬에서 회원가입을 할 수 없었다.
- 범위: `compose.yaml`에 `mailpit`(`axllent/mailpit:v1.34`, 화면 `127.0.0.1:8025`, SMTP는 PC에 열지 않음, 내장 `readyz` healthcheck)을 추가하고 백엔드 `SPRING_MAIL_HOST`를 `mailpit`으로 바꿨다. 백엔드는 mailpit이 healthy일 때 시작한다. `verify-runtime.sh`·`.ps1`과 각 테스트의 서비스 목록에 mailpit을 넣고 `docs/docker-development.md`에 사용법을 적었다. 백엔드·프론트 코드와 운영 메일 설정은 바꾸지 않았다.
- 실제 확인(macOS Docker, `docker compose up -d --build --wait`로 현재 소스 재빌드):
  - 변경 전 `/api/email/send` 500을 재현했다.
  - 변경 후 5개 서비스 모두 healthy, `bash scripts/verify-runtime.sh` 통과, `bash scripts/tests/verify-runtime.test.sh` 통과.
  - `/api/email/send` 200, 메일이 Mailpit에 도착했다(제목 "이메일 인증").
  - 내장 브라우저(`127.0.0.1:3000/signup`): 중복확인 → 인증번호 발송 → Mailpit의 번호 입력 → 인증 성공 후 나머지 가입 입력란이 열리는 것까지 확인했다. 가입 완료(주소 검색 포함)는 하지 않았다.
  - 확인 후 테스트 메일과 Redis의 인증 키를 지웠다.
- 미확인: Windows PowerShell의 `verify-runtime.ps1`과 그 테스트는 실행하지 않았다(macOS에 pwsh 없음). 실제 Gmail SMTP 발송은 범위 밖이다.
- 따로 남긴 문제: 예상 못한 오류가 로그 없이 500으로만 응답돼 원인을 찾기 어렵다(#39).

## 예상 못한 오류의 서버 로그 기록 (#39, 2026-12-09)

- 문제: `GlobalExceptionHandler.handleException`이 예상 못한 예외를 500 `INTERNAL_SERVER_ERROR`로만 응답하고 로그를 남기지 않았다. Docker 로컬의 메일 발송 실패(#38)도 백엔드 로그가 비어 있어 원인을 설정·요청부터 하나씩 확인해야 했다.
- 범위: 예상 못한 예외를 ERROR로 로그에 남긴다. 메시지는 `처리되지 않은 예외: {메서드} {경로}`이고 예외와 스택을 함께 남긴다. 쿼리 문자열·요청 본문·헤더는 토큰·인증번호가 들어올 수 있어 남기지 않는다. 응답 형식과 `CustomException` 처리는 바꾸지 않았다.
- 테스트: `GlobalExceptionHandlerLoggingTest` 2개(SpringBootTest·MockMvc, 실제 Security 필터 체인, `OutputCaptureExtension`).
  - 예상 못한 예외: 응답은 기존 500 형식이고, 로그에 요청 메서드·경로, 예외 종류·메시지, 스택이 남는다. 쿼리 값과 요청 본문의 이메일은 로그에 없다. 수정 전 코드에서 실패했다(로그 없음).
  - 업무 예외(`CustomException`): 429 응답이고 "처리되지 않은 예외" 로그가 없다(수정 전후 모두 통과하는 고정 검사).
- macOS JDK 17 컨테이너(Docker 소켓 연결, `NIMN_REQUIRE_DOCKER_TESTS=true`): `gradlew test bootJar --rerun` 종료 코드 0, 백엔드 테스트 150개 통과·건너뜀 0.
- Docker 실제 확인(백엔드 재빌드): Mailpit을 잠시 멈추고 `POST /api/email/send?token=…`을 보내 500을 받았다. 로그에 `처리되지 않은 예외: POST /api/email/send`, `MailSendException`(mailpit:1025 연결 실패), `MailService.sendCode`부터의 스택이 남았고, 쿼리 값과 이메일은 없었다. 확인 후 Mailpit을 다시 켰다.
- 발견한 기존 문제(이번 범위 밖): Spring이 클라이언트 오류로 던지는 예외도 이 처리기로 들어와 500이 된다. 예: 필수 파라미터 없는 `GET /api/users/isExist`, 본문 없는 `POST /api/email/send`. 이번 수정 뒤에는 이 요청들도 ERROR 로그로 남는다. 4xx로 바꾸는 것은 응답 동작 변경이라 별도로 다룬다.

## 잘못된 요청의 4xx 응답 (#47, 2026-12-09)

- 문제: `GlobalExceptionHandler`의 `@ExceptionHandler(Exception.class)`가 Spring MVC의 클라이언트 오류 예외까지 잡아 500으로 응답했다. #39 이후에는 이 요청들이 ERROR 로그와 스택으로 남아 실제 장애 로그와 섞였다.
- 변경: 아래 예외를 4xx와 기존 `ErrorResponse` 형식으로 응답한다. 로그는 WARN 한 줄(`잘못된 요청: {메서드} {경로} ({예외 종류})`)로 남긴다. 예외 메시지에는 요청 본문 일부나 파라미터 값이 들어갈 수 있어 남기지 않는다.
  - 400 `INVALID_INPUT`: 필수 파라미터·파트·헤더·쿠키 누락, 타입 변환 실패, 본문 읽기 실패(본문 없음·JSON 오류), `@Valid` 검증 실패
  - 405 `METHOD_NOT_ALLOWED`: `Allow` 헤더 포함
  - 415 `UNSUPPORTED_MEDIA_TYPE`
  - 404 `RESOURCE_NOT_FOUND`: 없는 경로. 비로그인 요청은 인가 규칙이 먼저 적용되어 그대로 401이다.
  - `ErrorCode`에 `METHOD_NOT_ALLOWED`·`UNSUPPORTED_MEDIA_TYPE`을 추가했다. 예상 못한 예외(500, ERROR 로그)와 `CustomException` 처리는 그대로다.
- 테스트: `GlobalExceptionHandlerLoggingTest`를 `GlobalExceptionHandlerTest`로 이름을 바꾸고 7개를 추가했다(SpringBootTest·MockMvc, 실제 Security 필터 체인). 파라미터 누락, 본문 없음·깨진 JSON, `text/plain` 본문, 경로 변수 타입 오류, 지원하지 않는 메서드, 로그인 후 없는 경로, 비로그인 없는 경로를 확인한다. 각 요청이 4xx 응답과 공통 형식을 받고 "처리되지 않은 예외" 로그가 없는지 본다. 비로그인 없는 경로(401)를 뺀 6개는 수정 전 코드에서 모두 500으로 실패했다.
- macOS JDK 17 컨테이너(Docker 소켓 연결, `NIMN_REQUIRE_DOCKER_TESTS=true`): `gradlew test bootJar --rerun` 종료 코드 0, 백엔드 테스트 157개 통과·건너뜀 0.
- Docker 실제 확인(백엔드 재빌드):
  - 파라미터 없는 `GET /api/users/isExist`, 본문 없는·깨진 `POST /api/email/send` → 400 `INVALID_INPUT`
  - `text/plain` 본문 → 415
  - 비로그인 없는 경로 → 401
  - 정상 요청 → 200
  - 로그에는 WARN 한 줄씩만 남았다.
- 프론트 영향: 500 상태를 직접 비교하는 곳은 결제 확인(`api/payment.js`)의 "코드 없는 5xx는 다시 확인 가능" 처리뿐이다. 새 4xx 응답에는 항상 `code`가 있어 이 분기에 해당하지 않는다.
- 남은 한계: 업로드 크기 초과(`MaxUploadSizeExceededException`)는 이번 범위에 넣지 않아 여전히 500이다(#49에서 처리). 응답 형식 협상 실패도 500이라고 적었으나, 응답은 이미 406이었고 서버 오류 로그로 남는 것이 문제였다(#51에서 처리). Swagger의 엔드포인트별 400·405·415 설명은 추가하지 않았다.

## 업로드 크기 초과의 413 응답 (#49, 2026-12-09)

- 문제: 업로드 크기 제한(`spring.servlet.multipart.max-file-size=10MB`, `max-request-size=15MB`)을 넘는 이미지 업로드·수정 요청(관리자 전용)에서 두 가지가 잘못됐다.
  - `MaxUploadSizeExceededException`이 `@ExceptionHandler(Exception.class)`로 가서 500과 ERROR 로그·스택으로 남았다.
  - 요청 제한(15MB)을 넘는 경우에는 Tomcat이 남은 본문을 읽어 버리는 한도(`max-swallow-size`, 기본 2MB)를 넘어 연결을 끊었다. 클라이언트는 응답을 받지 못했다(테스트에서 `IOException: chunked transfer encoding`).
- 변경:
  - `MaxUploadSizeExceededException`을 413 `PAYLOAD_TOO_LARGE`와 공통 `ErrorResponse` 형식으로 응답한다. 메시지는 "파일이 너무 큽니다. 이미지는 10MB 이하로 올려주세요."이다. 로그는 #47과 같이 WARN 한 줄이다.
  - `server.tomcat.max-swallow-size=20MB`로 바꿔, 요청 제한을 조금 넘는 요청도 응답을 받게 했다.
  - 이미지 업로드·수정 API의 Swagger 응답에 200·413을 적었다. `@ApiResponse`를 하나만 넣으면 기본 200 응답이 문서에서 빠져서 200도 함께 적었다.
- 테스트: `UploadSizeLimitTest` 3개. MockMvc는 멀티파트 크기 검사를 거치지 않아서, 실제 Tomcat 포트(`RANDOM_PORT`)와 관리자 Access Token, 운영과 같은 크기 설정으로 보낸다.
  - 파일 11MB → 413
  - 요청 16MB → 413
  - 1KB 정상 업로드 → 200
  - 413 경우에는 "처리되지 않은 예외" 로그가 없다.
  - 수정 전 코드에서는 11MB가 500, 16MB가 연결 오류로 실패했다. `max-swallow-size`만 기본값(2MB)으로 되돌리면 16MB 테스트만 다시 연결 오류로 실패했다. 이 설정이 실제로 필요함을 확인한 것이다.
- macOS JDK 17 컨테이너(Docker 소켓 연결, `NIMN_REQUIRE_DOCKER_TESTS=true`): `gradlew test bootJar --rerun` 종료 코드 0, 백엔드 테스트 160개 통과·건너뜀 0. Swagger 200 응답을 보완한 뒤에는 Docker 백엔드 재빌드와 아래 실제 확인만 다시 했다.
- Docker 실제 확인(백엔드 재빌드):
  - 임시 계정 준비: Mailpit 인증으로 가입하고 DB에서 관리자 권한을 준 뒤 로그인했다.
  - 1KB → 200, 11MB·16MB `POST /api/image` → 413, 16MB `PUT /api/image/1` → 413. 로그에는 WARN 한 줄씩만 남았다.
  - `/api-docs`에서 업로드·수정이 200·413을 갖는 것을 확인했다.
  - 확인 후 임시 계정, 업로드 이미지, Redis 키, Mailpit 메일을 지웠다.
- 남은 한계:
  - 20MB를 넘게 남은 요청은 여전히 연결이 끊긴다.
  - 배포에서 nginx 같은 프록시를 앞에 두면 그쪽 본문 제한(`client_max_body_size`, 기본 1MB)이 먼저 적용된다. 현재 백엔드 배포는 프록시 없이 `java -jar`이고 배포가 멈춰 있어 확인하지 않았다.
  - 406(응답 형식 협상 실패)은 여전히 500이라고 적었으나, 응답은 이미 406이었고 서버 오류 로그로 남는 것이 문제였다(#51에서 처리).

## 응답 형식 불일치(406)의 로그와 없는 이미지의 404 (#51·#52, 2026-12-09)

- 문제:
  - #51: `Accept`에 맞는 응답 형식이 없을 때(`HttpMediaTypeNotAcceptableException`) 응답은 406이었다. 그러나 `@ExceptionHandler(Exception.class)`가 먼저 잡아 "처리되지 않은 예외" ERROR와 스택을 남겼다. 이어 500 JSON을 쓰려다 실패해("Failure in @ExceptionHandler") Spring 기본 처리기가 본문 없는 406으로 끝냈다. 같은 원인으로, JSON을 받지 않는 요청(예: `Accept: image/png`)이 다른 이유로 실패하면 오류 본문을 쓰지 못해 빈 응답이나 Servlet 예외가 됐다.
  - #52: `ImageServiceImpl.downloadImage`·`updateImage`가 없는 이미지에 `RuntimeException`을 던져 500과 ERROR 로그가 됐다. 공개 API인 `GET /api/image/*`도 해당한다. `deleteImage`는 없는 ID여도 `true`를 돌려줬다.
- 변경:
  - `GlobalExceptionHandler`의 모든 오류 응답은 `Content-Type: application/json`으로 고정한다. Content-Type을 정해 두면 Spring이 Accept·`produces`와 맞추지 않고 그대로 쓴다. 그래서 `Accept: image/png`인 요청도 공통 오류 본문을 받는다.
  - `HttpMediaTypeNotAcceptableException` → 406 `NOT_ACCEPTABLE`(새 `ErrorCode`), WARN 한 줄.
  - 이미지 조회·수정·삭제에서 없는 ID는 `CustomException(RESOURCE_NOT_FOUND)` → 404. 삭제도 조회·수정과 맞춰 404로 바꿨다(관리자 전용).
  - 이미지 API Swagger에 404를 추가했다(조회 200·404, 수정 200·404·413, 삭제 200·404).
  - #47·#49 기록의 "406은 여전히 500" 문장을 실제 동작에 맞게 고쳤다.
- 테스트(SpringBootTest·MockMvc, 실제 Security 필터 체인, `OutputCaptureExtension`):
  - `GlobalExceptionHandlerTest`에 2개 추가.
    - `Accept: image/png`·`application/xml` → 406 JSON, "처리되지 않은 예외"·"Failure in @ExceptionHandler" 없음
    - `Accept: image/png`로 보낸 요청이 예상 못한 예외로 실패해도 500 JSON 본문을 받음
  - `ImageNotFoundTest` 3개 추가.
    - 비로그인 조회(기본·`Accept: image/png`) → 404
    - 관리자 수정·삭제 → 404
    - 있는 이미지 조회·삭제는 그대로 200
  - 수정 전 코드에서 새 테스트 중 4개가 실패했다(406 본문 없음, Servlet 예외, 이미지 500 두 건). 있는 이미지 테스트는 수정 전에도 통과하는 고정 검사다.
- macOS JDK 17 컨테이너(Docker 소켓 연결, `NIMN_REQUIRE_DOCKER_TESTS=true`): `gradlew test bootJar --rerun` 종료 코드 0, 백엔드 테스트 165개 통과·건너뜀 0.
- Docker 실제 확인(백엔드 재빌드):
  - `isExist`에 `Accept: image/png`·`application/xml` → 406 JSON `NOT_ACCEPTABLE`, 로그는 WARN 한 줄씩
  - 정상 `isExist` → 200
  - `GET /api/image/999999`(Accept 없음·`image/png`·브라우저 `<img>` 형식) → 모두 404 JSON
  - `/api-docs`에서 이미지 API 응답 코드 확인
- 남은 한계: 406에서 JSON 본문을 보내는 것은 클라이언트가 원하지 않는 형식이지만, HTTP 표준은 오류 응답에서 Accept를 무시하는 것을 허용한다. 공통 오류 형식을 유지하려고 이렇게 정했다.

## 이전 로컬 Docker 구성 정리 (#54, 2026-12-09)

- 문제: 로컬 Docker 구성이 둘이었다. 루트 `compose.yaml`(프론트·백엔드·MySQL·Redis·Mailpit)과 이전 구성 `Backend/compose.yml`(MySQL·Redis만, 백엔드는 PC에서 `bootRun`)이다. 이전 구성에는 다음 문제가 있었다.
  - 이미지 버전이 고정되지 않았다.
  - 데이터 볼륨이 없었다.
  - MySQL(root, 저장소에 적힌 데모 비밀번호)과 비밀번호 없는 Redis가 `0.0.0.0:3306`·`6379`에 열려, 같은 네트워크의 다른 기기에서 접속할 수 있었다.
  - `nimn.env.example`과 `docs/development.md`는 여전히 이 구성을 가리켰다.
- 변경:
  - `Backend/compose.yml`을 삭제했다.
  - 백엔드만 PC에서 실행할 때도 루트에서 `docker compose up -d mysql redis mailpit`으로 필요한 서비스만 띄운다.
  - `nimn.env.example`은 루트 구성을 가리킨다: `127.0.0.1:3307/nimn_docker`, 사용자 `nimn`, 비밀번호는 루트 `.env`의 `DOCKER_MYSQL_PASSWORD`, Redis 6380, SMTP 1025. Docker 백엔드와 같은 DB라 데이터가 이어진다.
  - PC 백엔드가 메일을 보낼 수 있게 Mailpit SMTP를 `127.0.0.1:1025`에 열었다.
  - `docs/development.md`(실행 기준·환경변수 표, 3절), `docs/docker-development.md`, `docs/README.md`, `Backend/AGENTS.md`를 고쳤다.
  - `application.properties`의 기본 DB 주소(`localhost:3306/nimn`)는 배포(EC2에서 같은 서버의 MySQL·Redis 사용)가 기대는 값이라 바꾸지 않았다.
- 실제 확인(macOS, 로컬 JDK 21로 Gradle 툴체인 JDK 17 실행):
  - `docker compose config` 통과.
  - Docker 백엔드만 멈추고 PC에서 `bash ./gradlew bootRun` 실행. 개인 `nimn.env`는 건드리지 않았다. 대신 `nimn.env.example`에 루트 `.env` 비밀번호와 임시 JWT 키만 채운 임시 파일을 `SPRING_CONFIG_IMPORT`로 읽혔고, 확인 후 지웠다.
  - 이메일 인증번호 발송 200(Mailpit에 도착), 인증·가입 201, 로그인 200(Access Token 발급), `isExist` true.
  - 가입한 회원이 Docker MySQL `nimn_docker`에, 세션 키가 Docker Redis(6380)에 저장된 것을 확인했다.
  - 확인 후 임시 계정·Redis 키·메일을 지우고 PC 백엔드를 멈췄다.
  - 다시 `docker compose up -d`로 전체를 띄워 5개 서비스 healthy, 백엔드 API 200, 프론트 200을 확인했다.
  - Mailpit SMTP는 `127.0.0.1:1025`에서만 열리고 이 PC의 LAN 주소에서는 닫혀 있었다.
- 함께 고친 문제: `Backend/gradlew`가 Git에 실행 권한 없이(100644) 저장돼 있어, macOS·Linux에서 문서의 `./gradlew bootRun`이 `permission denied`로 실패했다(위 실제 확인은 `bash ./gradlew`로 했다). CI·배포 워크플로는 `chmod +x` 또는 `bash`로 실행해 드러나지 않았다. Git 권한을 100755로 바꾸고, macOS에서 `./gradlew --version`이 바로 실행되는 것(Gradle 8.14)을 확인했다. 다른 `.sh` 스크립트는 이미 실행 권한이 있다.
- 남은 한계: Windows PowerShell 경로는 실행하지 않았다(명령은 같은 Compose 서비스 지정 방식).
