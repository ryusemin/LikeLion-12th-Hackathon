import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import DietPaymentComplete from './DietPaymentComplete';

const json = (status, body) => Promise.resolve({ ok: status < 400, status, json: () => Promise.resolve(body) });

let paymentResponse;

const paymentCalls = () => global.fetch.mock.calls.filter(([url]) => url.includes('/api/payment'));

const renderAt = (entry) => render(
  <MemoryRouter initialEntries={[entry]}>
    <DietPaymentComplete />
  </MemoryRouter>
);

beforeEach(() => {
  localStorage.clear();
  localStorage.setItem('Meal', '[]');
  paymentResponse = () => json(201, { id: 'PAY_ORDER1', totalPrice: 7000, status: 'PAID' });
  global.fetch = jest.fn((url) => {
    if (url.includes('/api/auth/refresh')) return json(200, { accessToken: 'access-token' });
    if (url.includes('/api/payment')) return paymentResponse();
    return json(404, {});
  });
});

afterEach(() => {
  delete global.fetch;
});

test('모바일 결제 복귀는 주소의 결제번호와 주문번호로 서버 확인을 요청한 뒤 완료를 보여준다', async () => {
  renderAt('/dietpaymentcomplete?imp_uid=imp_123&merchant_uid=ORDER1&imp_success=true');

  expect(screen.getByText('결제를 확인하고 있습니다')).toBeInTheDocument();
  expect(await screen.findByText('결제 완료!')).toBeInTheDocument();
  expect(screen.getByText('PAY_ORDER1')).toBeInTheDocument();
  expect(paymentCalls()).toHaveLength(1);
  expect(JSON.parse(paymentCalls()[0][1].body)).toEqual({ paymentUid: 'imp_123', orderId: 'ORDER1' });
  await waitFor(() => expect(localStorage.getItem('Meal')).toBeNull());
});

test('서버가 결제를 환불했다고 답하면 완료 대신 안내를 보여주고 식단 데이터를 지우지 않는다', async () => {
  paymentResponse = () => json(409, { code: 'PAYMENT_REFUNDED' });

  renderAt('/dietpaymentcomplete?imp_uid=imp_123&merchant_uid=ORDER1');

  expect(await screen.findByText('결제를 확인하지 못했습니다')).toBeInTheDocument();
  expect(screen.getByText(/결제를 취소했습니다/)).toBeInTheDocument();
  expect(screen.queryByText('결제 완료!')).not.toBeInTheDocument();
  expect(localStorage.getItem('Meal')).toBe('[]');
});

test('모바일 결제가 실패해 돌아오면 서버 확인 없이 실패 내용을 보여준다', async () => {
  renderAt('/dietpaymentcomplete?imp_uid=imp_123&merchant_uid=ORDER1&imp_success=false&error_msg=%EC%82%AC%EC%9A%A9%EC%9E%90%20%EC%B7%A8%EC%86%8C');

  expect(await screen.findByText('사용자 취소')).toBeInTheDocument();
  expect(paymentCalls()).toHaveLength(0);
});

test('결제 확인이 일시적으로 실패하면 새로 결제하지 않고 같은 결제를 다시 확인할 수 있다', async () => {
  paymentResponse = () => json(502, { code: 'PAYMENT_GATEWAY_ERROR' });

  renderAt('/dietpaymentcomplete?imp_uid=imp_123&merchant_uid=ORDER1');

  expect(await screen.findByText(/새로 결제하지 말고/)).toBeInTheDocument();
  paymentResponse = () => json(201, { id: 'PAY_ORDER1', totalPrice: 7000, status: 'PAID' });
  fireEvent.click(screen.getByRole('button', { name: '결제 다시 확인' }));

  expect(await screen.findByText('결제 완료!')).toBeInTheDocument();
  expect(paymentCalls()).toHaveLength(2);
  expect(paymentCalls().map(([, init]) => JSON.parse(init.body))).toEqual([
    { paymentUid: 'imp_123', orderId: 'ORDER1' },
    { paymentUid: 'imp_123', orderId: 'ORDER1' },
  ]);
});

test('환불처럼 다시 확인해도 바뀌지 않는 결과에는 다시 확인 버튼을 보여주지 않는다', async () => {
  paymentResponse = () => json(409, { code: 'PAYMENT_REFUNDED' });

  renderAt('/dietpaymentcomplete?imp_uid=imp_123&merchant_uid=ORDER1');

  expect(await screen.findByText('결제를 확인하지 못했습니다')).toBeInTheDocument();
  expect(screen.queryByRole('button', { name: '결제 다시 확인' })).not.toBeInTheDocument();
});

test('성공 응답의 본문을 받지 못하면 같은 결제를 다시 확인할 수 있다', async () => {
  paymentResponse = () => Promise.resolve({ ok: true, status: 201, json: () => Promise.reject(new TypeError('network')) });

  renderAt('/dietpaymentcomplete?imp_uid=imp_123&merchant_uid=ORDER1');

  expect(await screen.findByText(/새로 결제하지 말고/)).toBeInTheDocument();
  expect(screen.getByRole('button', { name: '결제 다시 확인' })).toBeInTheDocument();
});

test('결제 확인을 기다리는 동안 다른 탭에서 새로 고른 식단은 지우지 않는다', async () => {
  let resolvePayment;
  paymentResponse = () => new Promise((resolve) => { resolvePayment = resolve; });

  renderAt('/dietpaymentcomplete?imp_uid=imp_123&merchant_uid=ORDER1');
  await waitFor(() => expect(paymentCalls()).toHaveLength(1));
  localStorage.setItem('Meal', '[{"day":"new"}]');
  resolvePayment({ ok: true, status: 201, json: () => Promise.resolve({ id: 'PAY_ORDER1', totalPrice: 7000, status: 'PAID' }) });

  expect(await screen.findByText('결제 완료!')).toBeInTheDocument();
  await waitFor(() => expect(localStorage.getItem('isPay')).toBe('true'));
  expect(localStorage.getItem('Meal')).toBe('[{"day":"new"}]');
});
