package com.vrtx.ledger.api.dto.response;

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
public class LedgerResponse {

    private UUID accountId;
    private String accountNumber;
    private String accountName;
    private BigDecimal balance;
    private BigDecimal totalDebits;
    private BigDecimal totalCredits;
    private String currency;
    private List<LedgerEntry> transactions;
    private int page;
    private int size;
    private long totalElements;
    private int totalPages;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class LedgerEntry {
        private UUID transactionId;
        private String transactionReference;
        private String transactionType;
        private String entryType;
        private BigDecimal amount;
        private String currency;
        private String description;
        private OffsetDateTime timestamp;
    }
}
