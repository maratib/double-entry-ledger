package com.vrtx.ledger.api.controller;

import com.vrtx.ledger.api.dto.response.LedgerResponse;
import com.vrtx.ledger.service.TransactionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/accounts")
@RequiredArgsConstructor
@Slf4j
@Tag(name = "Account Management", description = "Endpoints for accounts auditing and queries")
public class AccountController {

    private final TransactionService transactionService;

    @GetMapping("/{id}/ledger")
    @Operation(summary = "Get account ledger", description = "Retrieves a paginated list of transaction entries for a specific account, including balance summaries")
    public ResponseEntity<LedgerResponse> getAccountLedger(
            @PathVariable UUID id,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        log.info("Fetching ledger for account: {}", id);
        LedgerResponse response = transactionService.getAccountLedger(id, page, size);
        return ResponseEntity.ok(response);
    }
}
