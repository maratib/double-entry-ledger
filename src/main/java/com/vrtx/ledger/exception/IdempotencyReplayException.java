package com.vrtx.ledger.exception;

import com.vrtx.ledger.api.dto.response.TransactionResponse;
import lombok.Getter;

@Getter
public class IdempotencyReplayException extends RuntimeException {
    private final TransactionResponse response;

    public IdempotencyReplayException(TransactionResponse response) {
        super("Idempotency replay");
        this.response = response;
    }
}
