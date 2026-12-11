package com.mazensm.ledger.transaction;

import com.mazensm.ledger.account.Account;
import com.mazensm.ledger.account.AccountRepository;
import com.mazensm.ledger.common.LedgerException;
import com.mazensm.ledger.transaction.LedgerTransaction.Kind;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The only code that moves money. Every operation becomes one balanced {@link LedgerTransaction}:
 * it locks the accounts involved (in a fixed order, so there are no deadlocks), checks the rules,
 * writes the entries and updates cached balances, all in one database transaction.
 */
@Service
public class LedgerService {

    private final AccountRepository accounts;
    private final TransactionRepository transactions;

    public LedgerService(AccountRepository accounts, TransactionRepository transactions) {
        this.accounts = accounts;
        this.transactions = transactions;
    }

    @Transactional
    public LedgerTransaction deposit(UUID accountId, long amountMinor, String description) {
        requirePositive(amountMinor);
        Account account = accounts.findById(accountId).orElseThrow(() -> LedgerException.notFound("Account", accountId));
        Account external = accounts.systemAccount(account.getCurrency());
        return post(Kind.DEPOSIT, description, null, Map.of(external.getId(), -amountMinor, accountId, amountMinor));
    }

    @Transactional
    public LedgerTransaction withdraw(UUID accountId, long amountMinor, String description) {
        requirePositive(amountMinor);
        Account account = accounts.findById(accountId).orElseThrow(() -> LedgerException.notFound("Account", accountId));
        Account external = accounts.systemAccount(account.getCurrency());
        return post(Kind.WITHDRAWAL, description, null, Map.of(accountId, -amountMinor, external.getId(), amountMinor));
    }

    @Transactional
    public LedgerTransaction transfer(UUID fromId, UUID toId, long amountMinor, String description) {
        requirePositive(amountMinor);
        if (fromId.equals(toId)) {
            throw new LedgerException(HttpStatus.UNPROCESSABLE_ENTITY, "same-account", "Cannot transfer to the same account");
        }
        return post(Kind.TRANSFER, description, null, Map.of(fromId, -amountMinor, toId, amountMinor));
    }

    /**
     * Undo a transaction by posting its exact opposite. The original is never edited, so the
     * full history stays auditable. Fails if the money has already been spent elsewhere.
     */
    @Transactional
    public LedgerTransaction reverse(UUID transactionId, String reason) {
        LedgerTransaction original = transactions.findWithEntries(transactionId)
                .orElseThrow(() -> LedgerException.notFound("Transaction", transactionId));
        if (original.getKind() == Kind.REVERSAL) {
            throw new LedgerException(HttpStatus.CONFLICT, "cannot-reverse-reversal", "A reversal cannot itself be reversed");
        }
        if (transactions.existsByReversesId(transactionId)) {
            throw new LedgerException(HttpStatus.CONFLICT, "already-reversed", "Transaction " + transactionId + " was already reversed");
        }
        Map<UUID, Long> legs = new LinkedHashMap<>();
        for (Entry e : original.getEntries()) {
            legs.merge(e.getAccount().getId(), -e.getAmountMinor(), Long::sum);
        }
        String description = reason == null || reason.isBlank() ? "Reversal of " + transactionId : reason;
        return post(Kind.REVERSAL, description, transactionId, legs);
    }

    private LedgerTransaction post(Kind kind, String description, UUID reversesId, Map<UUID, Long> legs) {
        long net = legs.values().stream().mapToLong(Long::longValue).sum();
        if (net != 0) {
            throw new IllegalStateException("Unbalanced transaction: legs sum to " + net);
        }

        // Lock every account involved, always in id order (see AccountRepository#lockAllInOrder).
        List<Account> locked = accounts.lockAllInOrder(legs.keySet());
        if (locked.size() != legs.size()) {
            Set<UUID> found = locked.stream().map(Account::getId).collect(Collectors.toSet());
            UUID missing = legs.keySet().stream().filter(id -> !found.contains(id)).findFirst().orElseThrow();
            throw LedgerException.notFound("Account", missing);
        }
        Set<String> currencies = locked.stream().map(Account::getCurrency).collect(Collectors.toSet());
        if (currencies.size() > 1) {
            throw new LedgerException(HttpStatus.UNPROCESSABLE_ENTITY, "currency-mismatch",
                    "All accounts in a transaction must share a currency, got " + currencies);
        }

        LedgerTransaction tx = new LedgerTransaction(kind, description, reversesId);
        for (Account account : locked) {
            long amount = legs.get(account.getId());
            long balanceAfter = account.apply(amount); // throws InsufficientFundsException on overdraft
            tx.addEntry(new Entry(tx, account, amount, balanceAfter));
        }
        if (tx.net() != 0) {
            throw new IllegalStateException("Entries do not balance");
        }
        return transactions.save(tx);
    }

    private static void requirePositive(long amountMinor) {
        if (amountMinor <= 0) {
            throw new LedgerException(HttpStatus.UNPROCESSABLE_ENTITY, "invalid-amount", "Amount must be greater than zero");
        }
    }
}
