package com.vrtx.ledger.api.controller;

import com.vrtx.ledger.api.dto.request.PaymentRequest;
import com.vrtx.ledger.api.dto.request.RefundRequest;
import com.vrtx.ledger.api.dto.request.SettlementRequest;
import com.vrtx.ledger.api.dto.request.TransferRequest;
import com.vrtx.ledger.api.dto.response.TransactionResponse;
import com.vrtx.ledger.service.TransactionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/transactions")
@RequiredArgsConstructor
@Slf4j
@Tag(name = "Transaction Management", description = "Endpoints for processing ledger transactions")
public class TransactionController {

    private final TransactionService transactionService;

    @PostMapping("/payment")
    @Operation(summary = "Process card payment", description = "Debits the customer, credits the merchant, and collects a fee if applicable")
    public ResponseEntity<TransactionResponse> processPayment(@Valid @RequestBody PaymentRequest request) {
        log.info("Received payment request with idempotency key: {}", request.getIdempotencyKey());
        TransactionResponse response = transactionService.processPayment(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @PostMapping("/refund")
    @Operation(summary = "Process refund / reversal", description = "Debits the merchant, credits the customer, and links the refund to the original payment")
    public ResponseEntity<TransactionResponse> processRefund(@Valid @RequestBody RefundRequest request) {
        log.info("Received refund request with idempotency key: {}", request.getIdempotencyKey());
        TransactionResponse response = transactionService.processRefund(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @PostMapping("/transfer")
    @Operation(summary = "Process wallet transfer", description = "Debits the source account and credits the target account")
    public ResponseEntity<TransactionResponse> processTransfer(@Valid @RequestBody TransferRequest request) {
        log.info("Received transfer request with idempotency key: {}", request.getIdempotencyKey());
        TransactionResponse response = transactionService.processTransfer(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @PostMapping("/settlement")
    @Operation(summary = "Process merchant settlement", description = "Debits the merchant and credits the settlement account")
    public ResponseEntity<TransactionResponse> processSettlement(@Valid @RequestBody SettlementRequest request) {
        log.info("Received settlement request with idempotency key: {}", request.getIdempotencyKey());
        TransactionResponse response = transactionService.processSettlement(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }
}
