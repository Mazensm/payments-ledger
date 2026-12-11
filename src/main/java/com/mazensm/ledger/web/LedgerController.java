package com.mazensm.ledger.web;

import com.mazensm.ledger.idempotency.IdempotencyService;
import com.mazensm.ledger.transaction.LedgerService;
import com.mazensm.ledger.web.Dtos.AccountResponse;
import com.mazensm.ledger.web.Dtos.CreateAccountRequest;
import com.mazensm.ledger.web.Dtos.MoneyRequest;
import com.mazensm.ledger.web.Dtos.PageResponse;
import com.mazensm.ledger.web.Dtos.ReconciliationReport;
import com.mazensm.ledger.web.Dtos.ReversalRequest;
import com.mazensm.ledger.web.Dtos.StatementLine;
import com.mazensm.ledger.web.Dtos.TransactionResponse;
import com.mazensm.ledger.web.Dtos.TransferRequest;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Validated
@RequestMapping("/api")
public class LedgerController {

    private static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    // Request fingerprints are ordered lists so the same request always hashes the same,
    // even across restarts (hash map iteration order can change between JVM runs).

    private final LedgerService ledger;
    private final LedgerQueries queries;
    private final IdempotencyService idempotency;

    public LedgerController(LedgerService ledger, LedgerQueries queries, IdempotencyService idempotency) {
        this.ledger = ledger;
        this.queries = queries;
        this.idempotency = idempotency;
    }

    @PostMapping("/accounts")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Open a customer account")
    public AccountResponse createAccount(@Valid @RequestBody CreateAccountRequest body) {
        return queries.createAccount(body.ownerName(), body.currency());
    }

    @GetMapping("/accounts/{id}")
    public AccountResponse account(@PathVariable UUID id) {
        return queries.account(id);
    }

    @GetMapping("/accounts/{id}/statement")
    @Operation(summary = "Entries for an account, newest first, with the balance after each one")
    public PageResponse<StatementLine> statement(
            @PathVariable UUID id,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "50") @Min(1) @Max(200) int size) {
        return queries.statement(id, page, size);
    }

    @PostMapping("/accounts/{id}/deposits")
    @Operation(summary = "Add money from outside the ledger. Requires an Idempotency-Key header.")
    public ResponseEntity<TransactionResponse> deposit(
            @RequestHeader(IDEMPOTENCY_KEY) String key, @PathVariable UUID id, @Valid @RequestBody MoneyRequest body) {
        return idempotency.execute(key, List.of("deposit", id, body), TransactionResponse.class,
                HttpStatus.CREATED, () -> TransactionResponse.from(ledger.deposit(id, body.amountMinor(), body.description())));
    }

    @PostMapping("/accounts/{id}/withdrawals")
    @Operation(summary = "Send money out of the ledger. Requires an Idempotency-Key header.")
    public ResponseEntity<TransactionResponse> withdraw(
            @RequestHeader(IDEMPOTENCY_KEY) String key, @PathVariable UUID id, @Valid @RequestBody MoneyRequest body) {
        return idempotency.execute(key, List.of("withdraw", id, body), TransactionResponse.class,
                HttpStatus.CREATED, () -> TransactionResponse.from(ledger.withdraw(id, body.amountMinor(), body.description())));
    }

    @PostMapping("/transfers")
    @Operation(summary = "Move money between two accounts. Requires an Idempotency-Key header.")
    public ResponseEntity<TransactionResponse> transfer(
            @RequestHeader(IDEMPOTENCY_KEY) String key, @Valid @RequestBody TransferRequest body) {
        return idempotency.execute(key, List.of("transfer", body), TransactionResponse.class, HttpStatus.CREATED,
                () -> TransactionResponse.from(ledger.transfer(body.fromAccountId(), body.toAccountId(),
                        body.amountMinor(), body.description())));
    }

    @GetMapping("/transactions/{id}")
    public TransactionResponse transaction(@PathVariable UUID id) {
        return queries.transaction(id);
    }

    @PostMapping("/transactions/{id}/reversal")
    @Operation(summary = "Post the exact opposite of a transaction. Requires an Idempotency-Key header.")
    public ResponseEntity<TransactionResponse> reverse(
            @RequestHeader(IDEMPOTENCY_KEY) String key, @PathVariable UUID id,
            @Valid @RequestBody(required = false) ReversalRequest body) {
        String reason = body == null ? null : body.reason();
        return idempotency.execute(key, List.of("reverse", id, String.valueOf(reason)),
                TransactionResponse.class, HttpStatus.CREATED,
                () -> TransactionResponse.from(ledger.reverse(id, reason)));
    }

    @GetMapping("/admin/reconciliation")
    @Operation(summary = "Verify that the books balance")
    public ReconciliationReport reconcile() {
        return queries.reconcile();
    }
}
