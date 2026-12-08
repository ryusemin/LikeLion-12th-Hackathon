package com.demo.nimn.service.payment;

import com.demo.nimn.dto.payment.*;

import java.time.LocalDate;
import java.util.List;

public interface PaymentService {
    PaymentDTO createImportPayment(PaymentRequestDTO request, String ownerEmail);
    PaymentDTO getPaymentByPaymentId(String paymentId, String ownerEmail);
    List<PaymentDTO> getPaymentByPurchaser(String purchaser);
    List<String> getUnpaidPurchasersInWeek(LocalDate targetDate);
    List<String> getPurchasersThisWeek();
    List<PaymentDTO> getAllPayments();
    Boolean deletePayment(String paymentId);
}
