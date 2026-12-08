import React, { useEffect, useRef, useState } from 'react';
import { useNavigate, useLocation } from 'react-router-dom';
import { verifyPayment } from '../api/payment';
import '../CSS/DietPaymentComplete.css';

// 결제창이 닫힌 뒤 들어오는 확인 화면이다. PC 결제창 콜백과 모바일 m_redirect_url 복귀가 모두
// 주소의 imp_uid·merchant_uid로 들어오고, 이 화면이 서버에 결제 확인을 요청한다 (#12).
function readPaymentResult(location) {
    const params = new URLSearchParams(location.search);
    const impUid = params.get('imp_uid');
    const merchantUid = params.get('merchant_uid');
    if (params.get('imp_success') === 'false' || params.get('error_code')) {
        return { failed: params.get('error_msg') || '결제에 실패했습니다.' };
    }
    if (impUid && merchantUid) {
        return { imp_uid: impUid, merchant_uid: merchantUid };
    }
    return { failed: '결제 정보를 찾을 수 없습니다. 주문 내역을 확인해주세요.' };
}

// 결제가 확인되면 지우는 식단 선택 임시 데이터.
const MEAL_DRAFT_KEYS = ["Meal", "checkMealLoad", "scrollIndex"];

function DietPaymentComplete() {
    const navigate = useNavigate();
    const location = useLocation();
    const [initial] = useState(() => readPaymentResult(location));
    const [payment, setPayment] = useState(null);
    const [error, setError] = useState(initial.failed ? { message: initial.failed, retryable: false } : null);
    // "결제 다시 확인"을 누를 때마다 1씩 올려 확인을 다시 요청한다.
    const [attempt, setAttempt] = useState(0);
    const verifiedAttempt = useRef(-1);
    // 화면에 들어올 때의 식단 임시 데이터. 확인을 기다리는 동안 다른 탭에서 새로 고른 식단은 지우지 않으려고 비교한다.
    const [mealDraftAtEntry] = useState(() => Object.fromEntries(MEAL_DRAFT_KEYS.map((key) => [key, localStorage.getItem(key)])));

    // 서버가 같은 결제의 재요청에 같은 결과를 주므로 다시 불러도 안전하다. StrictMode의 effect 재실행에는 한 번만 보낸다.
    useEffect(() => {
        if (initial.failed || verifiedAttempt.current === attempt) return;
        verifiedAttempt.current = attempt;
        verifyPayment(initial.imp_uid, initial.merchant_uid)
            .then((verified) => setPayment({
                imp_uid: initial.imp_uid,
                merchant_uid: initial.merchant_uid,
                paymentId: verified.id,
                totalPrice: verified.totalPrice,
            }))
            .catch((verifyError) => setError({ message: verifyError.message, retryable: Boolean(verifyError.retryable) }));
    }, [initial, attempt]);

    const handleRetry = () => {
        setError(null);
        setAttempt((current) => current + 1);
    };

    useEffect(() => {
        if (!payment) return;
        // 결제가 확인된 뒤에만, 들어올 때와 같은 값인 식단 임시 데이터를 정리한다.
        MEAL_DRAFT_KEYS.forEach((key) => {
            if (localStorage.getItem(key) === mealDraftAtEntry[key]) localStorage.removeItem(key);
        });
        localStorage.setItem("isPay", "true");
    }, [payment, mealDraftAtEntry]);

    const orderDetails = payment && {
        startDate: JSON.parse(localStorage.getItem("startDate")),
        endDate: JSON.parse(localStorage.getItem("endDate")),
        paymentId: payment.paymentId || 'N/A',
        imp_uid: payment.imp_uid || 'N/A',
        merchant_uid: payment.merchant_uid || 'N/A',
        totalPrice: payment.totalPrice || 0
    };

    const getDateRange = () => {
        if (orderDetails && orderDetails.startDate && orderDetails.endDate) {
            const startDate = new Date(orderDetails.startDate).toLocaleDateString('ko-KR', {
                year: 'numeric',
                month: 'long',
                day: 'numeric'
            });
            const endDate = new Date(orderDetails.endDate).toLocaleDateString('ko-KR', {
                year: 'numeric',
                month: 'long',
                day: 'numeric'
            });
            return `${startDate} ~ ${endDate}`;
        }
        return '';
    };

    const handleGoHome = () => {
        navigate('/');
    };

    const handleViewOrders = () => {
        navigate('/orderlist'); // 주문 내역 페이지로 이동
    };

    if (error || !payment) {
        return (
            <div className="diet-payment-complete-container">
                <div className="diet-payment-complete-header" role={error ? 'alert' : 'status'}>
                    <h1 className="diet-payment-complete-title">
                        {error ? '결제를 확인하지 못했습니다' : '결제를 확인하고 있습니다'}
                    </h1>
                    <p className="diet-payment-complete-subtitle">
                        {error ? error.message : '잠시만 기다려주세요.'}
                    </p>
                </div>
                {error && (
                    <div className="diet-payment-complete-button-section">
                        {error.retryable && (
                            <button className="diet-payment-complete-primary-btn" onClick={handleRetry}>
                                결제 다시 확인
                            </button>
                        )}
                        <button className="diet-payment-complete-secondary-btn" onClick={handleViewOrders}>
                            주문 내역 보기
                        </button>
                        <button className="diet-payment-complete-primary-btn" onClick={handleGoHome}>
                            홈으로 돌아가기
                        </button>
                    </div>
                )}
            </div>
        );
    }

    return (
        <div className="diet-payment-complete-container">
            {/* 성공 헤더 */}
            <div className="diet-payment-complete-header">
                <div className="diet-payment-complete-success-icon">
                    <div className="diet-payment-complete-simple-checkmark">
                        ✅
                    </div>
                </div>
                <h1 className="diet-payment-complete-title">결제 완료!</h1>
                <p className="diet-payment-complete-subtitle">주문이 성공적으로 처리되었습니다</p>
            </div>

            {/* 주문 정보 카드 */}
            <div className="diet-payment-complete-info-card">
                <h2 className="diet-payment-complete-section-title">📋 주문 정보</h2>
                
                <div className="diet-payment-complete-info-grid">
                    <div className="diet-payment-complete-info-item">
                        <span className="diet-payment-complete-info-label">주문 번호</span>
                        <span className="diet-payment-complete-info-value">{orderDetails?.merchant_uid || 'N/A'}</span>
                    </div>
                    <div className="diet-payment-complete-info-item">
                        <span className="diet-payment-complete-info-label">결제 번호</span>
                        <span className="diet-payment-complete-info-value">{orderDetails?.paymentId || 'N/A'}</span>
                    </div>
                    <div className="diet-payment-complete-info-item">
                        <span className="diet-payment-complete-info-label">식단 기간</span>
                        <span className="diet-payment-complete-info-value">{getDateRange()}</span>
                    </div>
                    <div className="diet-payment-complete-info-item">
                        <span className="diet-payment-complete-info-label">결제 금액</span>
                        <span className="diet-payment-complete-info-value highlight">
                            {orderDetails?.totalPrice ? orderDetails.totalPrice.toLocaleString() : '0'}원
                        </span>
                    </div>
                </div>
            </div>

            {/* 버튼 섹션 */}
            <div className="diet-payment-complete-button-section">
                <button 
                    className="diet-payment-complete-secondary-btn"
                    onClick={handleViewOrders}
                >
                    주문 내역 보기
                </button>
                <button 
                    className="diet-payment-complete-primary-btn"
                    onClick={handleGoHome}
                >
                    홈으로 돌아가기
                </button>
            </div>
        </div>
    );
}

export default DietPaymentComplete;
