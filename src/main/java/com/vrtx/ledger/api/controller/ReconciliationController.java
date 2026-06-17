package com.vrtx.ledger.api.controller;

import com.vrtx.ledger.api.dto.response.ReconciliationResponse;
import com.vrtx.ledger.service.ReconciliationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/transactions")
@RequiredArgsConstructor
@Slf4j
@Tag(name = "Ledger Reconciliation", description = "Endpoints for executing continuous ledger audits and mathematical sanity checks")
public class ReconciliationController {

    private final ReconciliationService reconciliationService;

    @GetMapping("/reconcile")
    @Operation(summary = "Run ledger reconciliation audit", description = "Performs mathematical verification on double-entry invariants, currency alignment, and global balances across the system")
    public ResponseEntity<ReconciliationResponse> runReconciliation() {
        log.info("Triggering system-wide ledger reconciliation check via API");
        ReconciliationResponse response = reconciliationService.runSystemReconciliation();
        return ResponseEntity.ok(response);
    }
}
