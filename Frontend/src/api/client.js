import { apiUrl } from '../config/endpoints';

// Access Token은 이 모듈의 변수에만 둔다. 브라우저 저장소에 남기지 않으며,
// 새로고침하면 HttpOnly Refresh 쿠키로 /api/auth/refresh를 호출해 다시 받는다 (#4).
let accessToken = null;
let restorePromise = null;
let refreshPromise = null;
// login·logout마다 바뀐다. 그 전에 시작한 재발급 결과가 늦게 도착하면 버린다.
let session = 0;
// 마지막 재발급이 일시 장애(5xx·네트워크)로 실패했는지. 로그인 세션이 없는 것(401 등)과 구분한다.
let refreshFailedTransiently = false;

// 여러 탭이 같은 Refresh 쿠키로 동시에 재발급하면 서버가 하나만 교체한다. 브라우저 잠금(Web Locks)으로
// 탭끼리 한 번에 하나씩 보내, 뒤 탭은 앞 탭이 받은 최신 쿠키로 재발급하게 한다 (#11). 잠금이 없는 브라우저는 바로 보낸다.
const REFRESH_LOCK = 'nimn-auth-refresh';
// 잠금을 쥔 탭의 요청(재발급·로그아웃)이 멈추면 모든 탭의 재발급이 기다린다. 시간 제한을 둬 잠금을 풀어 준다.
const REFRESH_TIMEOUT_MS = 10_000;
// ROTATED 직후에는 앞선 요청의 Set-Cookie가 아직 반영되지 않았을 수 있어 잠깐 기다렸다 다시 보낸다.
const ROTATED_RETRY_DELAY_MS = 300;

const wait = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

function timeoutSignal() {
  return typeof AbortSignal !== 'undefined' && typeof AbortSignal.timeout === 'function'
    ? AbortSignal.timeout(REFRESH_TIMEOUT_MS)
    : undefined;
}

function withRefreshLock(task) {
  const locks = typeof navigator !== 'undefined' ? navigator.locks : undefined;
  return locks && typeof locks.request === 'function' ? locks.request(REFRESH_LOCK, task) : task();
}

async function requestRefresh() {
  // 다른 탭·요청이 방금 교체했다는 응답(REFRESH_TOKEN_ROTATED)이면 세션은 살아 있다. 최신 쿠키로 한 번 더 보낸다.
  for (let attempt = 0; attempt < 2; attempt += 1) {
    if (attempt > 0) await wait(ROTATED_RETRY_DELAY_MS);
    const response = await fetch(apiUrl('/api/auth/refresh'), {
      method: 'POST',
      credentials: 'include',
      signal: timeoutSignal(),
    });
    if (response.ok) return { token: (await response.json()).accessToken || null, transient: false };
    const body = await response.json().catch(() => ({}));
    if (body.code !== 'REFRESH_TOKEN_ROTATED') return { token: null, transient: response.status >= 500 };
  }
  // 다시 보내도 교체 경합이면 세션이 끊긴 것은 아니므로 일시 장애처럼 다룬다.
  return { token: null, transient: true };
}

function refreshAccessToken() {
  // 같은 탭 안의 동시 재발급은 하나로 합친다. 탭끼리는 withRefreshLock으로 순서를 맞춘다.
  if (!refreshPromise) {
    const startedSession = session;
    const promise = withRefreshLock(() => requestRefresh().catch(() => ({ token: null, transient: true })))
      .then(({ token, transient }) => {
        if (startedSession !== session) return accessToken;
        if (token) {
          accessToken = token;
          refreshFailedTransiently = false;
        } else if (transient) {
          // 일시 장애(5xx·네트워크)는 로그아웃이 아니다. 토큰을 지우지 않아 다음 요청에서 다시 재발급을 시도한다.
          refreshFailedTransiently = true;
          // 페이지를 연 직후의 세션 복원이 일시 장애로 끝났다면 다음 요청에서 복원을 다시 시도한다.
          if (!accessToken) restorePromise = null;
        } else {
          accessToken = null;
          refreshFailedTransiently = false;
        }
        return token;
      })
      .finally(() => {
        if (refreshPromise === promise) refreshPromise = null;
      });
    refreshPromise = promise;
  }
  return refreshPromise;
}

// 페이지를 연 뒤 첫 요청 전에 한 번만 세션 복원을 시도한다.
function ensureSession() {
  if (!restorePromise) restorePromise = accessToken ? Promise.resolve() : refreshAccessToken();
  return restorePromise;
}

function send(path, options, token) {
  const headers = new Headers(options.headers);
  if (token) headers.set('Authorization', `Bearer ${token}`);
  return fetch(apiUrl(path), { ...options, headers, credentials: 'include' });
}

export async function apiFetch(path, options = {}) {
  await ensureSession();
  const sentToken = accessToken;
  const response = await send(path, options, sentToken);
  if (response.status !== 401 || !sentToken) return response;

  // 다른 요청이 이미 재발급했으면 그 토큰을 쓰고, 아니면 재발급한다. 재시도는 한 번뿐이다.
  // 재발급에 실패하면 이 요청만 비로그인으로 다시 보낸다. 공개 API는 손님 응답을 받는다.
  // 일시 장애였다면 토큰은 남아 있어, 다음 요청이 다시 401을 받고 재발급을 시도한다.
  const nextToken = accessToken !== sentToken ? accessToken : await refreshAccessToken();
  return send(path, options, nextToken);
}

export async function login(email, password) {
  const response = await fetch(apiUrl('/api/auth/login'), {
    method: 'POST',
    credentials: 'include',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ email, password }),
  });
  const body = await response.json().catch(() => ({}));
  if (!response.ok || !body.accessToken) return { ok: false, message: body.message };

  startSession(body.accessToken);
  return { ok: true, role: roleOf(accessToken) };
}

export async function logout() {
  try {
    // 다른 탭의 재발급과 겹치지 않게 같은 잠금 안에서 보낸다. 서버는 직전 토큰으로 와도 세션을 끝낸다 (#11).
    await withRefreshLock(() => fetch(apiUrl('/api/auth/logout'), {
      method: 'POST',
      credentials: 'include',
      signal: timeoutSignal(),
    }));
  } finally {
    startSession(null);
  }
}

function startSession(token) {
  session += 1;
  accessToken = token;
  restorePromise = Promise.resolve();
  refreshPromise = null;
  refreshFailedTransiently = false;
}

// 알림 WebSocket은 SockJS라 연결 요청에 Authorization 헤더를 붙일 수 없다. STOMP CONNECT 헤더로 Access Token을 보낸다 (#10).
// stompjs의 beforeConnect에서 연결·재연결마다 호출한다. WebSocket은 401로 재발급할 수 없으므로 만료가 가까우면 미리 재발급한다.
// 재발급이 일시 장애로 실패하면 기다렸다가 다시 시도하고, 로그인 세션이 없을 때만 연결을 멈춘다.
export async function authorizeNotificationSocket(client, retryDelayMs = 5000) {
  await ensureSession();
  while (client.active) {
    const needsRefresh = accessToken ? expiresWithin(accessToken, 30_000) : refreshFailedTransiently;
    const token = needsRefresh ? await refreshAccessToken() : accessToken;
    if (token) {
      client.connectHeaders = { Authorization: `Bearer ${token}` };
      return;
    }
    if (!refreshFailedTransiently) {
      // 로그인 세션이 없으면 거부될 연결을 반복하지 않는다.
      await client.deactivate();
      return;
    }
    await new Promise((resolve) => setTimeout(resolve, retryDelayMs));
  }
}

// JWT의 payload는 서명 없이도 읽을 수 있는 공개 정보다. 화면 분기에만 쓰고, 권한 판단은 서버가 한다.
function payloadOf(token) {
  try {
    const payload = token.split('.')[1].replace(/-/g, '+').replace(/_/g, '/');
    return JSON.parse(atob(payload));
  } catch {
    return {};
  }
}

function roleOf(token) {
  return payloadOf(token).role || null;
}

// 재발급 시점을 정하는 데만 쓴다. 만료 여부의 판단은 서버가 한다.
function expiresWithin(token, milliseconds) {
  const { exp } = payloadOf(token);
  return typeof exp === 'number' && exp * 1000 - Date.now() < milliseconds;
}
