package com.vrtx.ledger.api.dto.response;

import com.vrtx.ledger.domain.transaction.TransactionStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TransactionResponse {

    private UUID transactionId;
    private String transactionReference;
    private String transactionType;
    private TransactionStatus status;
    private String description;
    private BigDecimal totalAmount;
    private String currency;
    private List<EntryResponse> entries;
    private OffsetDateTime createdAt;
    private OffsetDateTime completedAt;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class EntryResponse {
        private UUID accountId;
        private String accountName;
        private String entryType;
        private BigDecimal amount;
        private String currency;
        private String description;
    }
}
