package com.vrtx.ledger.api.dto.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ReconciliationResponse {

    private boolean reconciled;
    private long totalTransactionsChecked;
    private long totalEntriesChecked;
    private List<UUID> unbalancedTransactionIds;
    private List<UUID> currencyMismatchEntryIds;
    private List<CurrencyDiscrepancy> globalDiscrepancies;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class CurrencyDiscrepancy {
        private String currency;
        private BigDecimal totalDebits;
        private BigDecimal totalCredits;
        private BigDecimal difference;
    }
}
