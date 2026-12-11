package com.mazensm.ledger.web;

import com.mazensm.ledger.account.Account;
import com.mazensm.ledger.transaction.Entry;
import com.mazensm.ledger.transaction.LedgerTransaction;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Currency;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;

/** Request and response bodies. Amounts are integers in minor units (cents) to avoid float errors. */
public final class Dtos {

    private Dtos() {}

    public record CreateAccountRequest(
            @NotBlank @Size(max = 120) String ownerName,
            @NotBlank @Size(min = 3, max = 3) String currency) {}

    public record MoneyRequest(
            @Positive long amountMinor,
            @Size(max = 255) String description) {}

    public record TransferRequest(
            @NotNull UUID fromAccountId,
            @NotNull UUID toAccountId,
            @Positive long amountMinor,
            @Size(max = 255) String description) {}

    public record ReversalRequest(@Size(max = 255) String reason) {}

    public record AccountResponse(
            UUID id, String ownerName, String currency, long balanceMinor, String balance, Instant createdAt) {

        public static AccountResponse from(Account a) {
            return new AccountResponse(a.getId(), a.getOwnerName(), a.getCurrency(), a.getBalanceMinor(),
                    format(a.getBalanceMinor(), a.getCurrency()), a.getCreatedAt());
        }
    }

    public record EntryLine(UUID accountId, long amountMinor, long balanceAfterMinor) {}

    public record TransactionResponse(
            UUID id, LedgerTransaction.Kind kind, String description, UUID reversesId, Instant createdAt,
            List<EntryLine> entries) {

        public static TransactionResponse from(LedgerTransaction t) {
            List<EntryLine> lines = t.getEntries().stream()
                    .map(e -> new EntryLine(e.getAccount().getId(), e.getAmountMinor(), e.getBalanceAfterMinor()))
                    .toList();
            return new TransactionResponse(t.getId(), t.getKind(), t.getDescription(), t.getReversesId(),
                    t.getCreatedAt(), lines);
        }
    }

    public record StatementLine(
            long entryId, UUID transactionId, LedgerTransaction.Kind kind, String description,
            long amountMinor, long balanceAfterMinor, Instant createdAt) {

        public static StatementLine from(Entry e) {
            LedgerTransaction t = e.getTransaction();
            return new StatementLine(e.getId(), t.getId(), t.getKind(), t.getDescription(),
                    e.getAmountMinor(), e.getBalanceAfterMinor(), e.getCreatedAt());
        }
    }

    public record PageResponse<T>(List<T> items, int page, int size, long totalItems, int totalPages) {

        public static <T> PageResponse<T> from(Page<T> page) {
            return new PageResponse<>(page.getContent(), page.getNumber(), page.getSize(),
                    page.getTotalElements(), page.getTotalPages());
        }
    }

    public record ReconciliationReport(
            boolean healthy, long sumOfAllEntries, long sumOfCachedBalances,
            List<UUID> unbalancedTransactions, List<UUID> accountsWithBalanceDrift) {}

    /** 12345 USD minor units -> "123.45". Uses each currency's own number of decimals. */
    public static String format(long minor, String currency) {
        int digits = Math.max(0, Currency.getInstance(currency).getDefaultFractionDigits());
        return BigDecimal.valueOf(minor, digits).toPlainString();
    }
}
