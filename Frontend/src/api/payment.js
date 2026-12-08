import { apiFetch } from './client';

// 서버 결제 확인 오류 코드별 안내 문구 (#12). 금액·주문이 맞지 않는 결제는 서버가 PG에서 환불한다.
const PAYMENT_ERROR_MESSAGES = {
  PAYMENT_VERIFICATION_FAILED: '결제 정보를 확인할 수 없습니다. 주문 내역을 확인해주세요.',
  PAYMENT_NOT_COMPLETED: '결제가 완료되지 않았습니다.',
  PAYMENT_REFUNDED: '주문에 반영할 수 없는 결제라 결제를 취소했습니다. 주문 내역을 확인해주세요.',
  PAYMENT_REFUND_REQUIRED: '결제 취소가 처리되지 않았습니다. 고객센터로 문의해주세요.',
  PAYMENT_GATEWAY_ERROR: '결제 확인이 지연되고 있습니다. 새로 결제하지 말고 잠시 후 결제를 다시 확인해주세요.',
  PAYMENT_RECORD_FAILED: '결제 결과를 저장하지 못했습니다. 새로 결제하지 말고 결제를 다시 확인해주세요.',
  RESOURCE_NOT_FOUND: '주문을 찾을 수 없습니다.',
};

// 같은 결제번호로 다시 확인하면 해결될 수 있는 실패. 이때 사용자가 새로 결제하면 이중 결제가 되므로 "다시 확인"을 안내한다.
const RETRYABLE_CODES = new Set(['PAYMENT_GATEWAY_ERROR', 'PAYMENT_RECORD_FAILED', 'INTERNAL_SERVER_ERROR']);

export class PaymentVerificationError extends Error {
  constructor(code, message, retryable) {
    super(message);
    this.code = code;
    this.retryable = retryable;
  }
}

// PG 결제번호(imp_uid)와 주문 ID로 서버에 결제 확인을 요청한다. PC 결제창 콜백과 모바일 결제 복귀 화면이 함께 쓴다.
// 서버는 같은 결제번호의 재요청에 기록된 결과를 그대로 돌려주므로 두 경로에서 겹쳐 호출해도 안전하다.
export async function verifyPayment(paymentUid, orderId) {
  let response;
  try {
    response = await apiFetch('/api/payment', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      credentials: 'include',
      body: JSON.stringify({ paymentUid, orderId: String(orderId) }),
    });
  } catch (networkError) {
    throw new PaymentVerificationError(undefined, '네트워크 오류로 결제를 확인하지 못했습니다. 새로 결제하지 말고 결제를 다시 확인해주세요.', true);
  }

  if (!response.ok) {
    const body = await response.json().catch(() => ({}));
    const retryable = RETRYABLE_CODES.has(body.code) || (!body.code && response.status >= 500);
    const message = PAYMENT_ERROR_MESSAGES[body.code]
      || (retryable
        ? '결제 확인 중 오류가 발생했습니다. 새로 결제하지 말고 결제를 다시 확인해주세요.'
        : `결제 확인 중 오류가 발생했습니다. 고객센터로 문의해주세요. (상태 코드: ${response.status})`);
    throw new PaymentVerificationError(body.code, message, retryable);
  }

  let payment;
  try {
    payment = await response.json();
  } catch (bodyError) {
    // 서버는 결제를 반영하고 응답했는데 본문을 받는 중 연결이 끊겼을 수 있다. 같은 결제를 다시 확인하면 기록된 결과를 받는다.
    throw new PaymentVerificationError(undefined, '결제 확인 응답을 받지 못했습니다. 새로 결제하지 말고 결제를 다시 확인해주세요.', true);
  }
  if (!payment || !payment.id) {
    throw new PaymentVerificationError(undefined, '결제 확인 응답을 처리하지 못했습니다. 주문 내역을 확인해주세요.', false);
  }
  return payment;
}
