package com.mazensm.ledger.web;

import com.mazensm.ledger.account.Account;
import com.mazensm.ledger.account.AccountRepository;
import com.mazensm.ledger.common.Currencies;
import com.mazensm.ledger.common.LedgerException;
import com.mazensm.ledger.transaction.EntryRepository;
import com.mazensm.ledger.transaction.TransactionRepository;
import com.mazensm.ledger.web.Dtos.AccountResponse;
import com.mazensm.ledger.web.Dtos.PageResponse;
import com.mazensm.ledger.web.Dtos.ReconciliationReport;
import com.mazensm.ledger.web.Dtos.StatementLine;
import com.mazensm.ledger.web.Dtos.TransactionResponse;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read side, plus account creation. Maps entities to DTOs inside a transaction. */
@Service
public class LedgerQueries {

    private final AccountRepository accounts;
    private final TransactionRepository transactions;
    private final EntryRepository entries;

    public LedgerQueries(AccountRepository accounts, TransactionRepository transactions, EntryRepository entries) {
        this.accounts = accounts;
        this.transactions = transactions;
        this.entries = entries;
    }

    @Transactional
    public AccountResponse createAccount(String ownerName, String currency) {
        return AccountResponse.from(accounts.save(Account.customer(ownerName.trim(), Currencies.requireSupported(currency))));
    }

    @Transactional(readOnly = true)
    public AccountResponse account(UUID id) {
        return AccountResponse.from(accounts.findById(id).orElseThrow(() -> LedgerException.notFound("Account", id)));
    }

    @Transactional(readOnly = true)
    public TransactionResponse transaction(UUID id) {
        return TransactionResponse.from(transactions.findWithEntries(id)
                .orElseThrow(() -> LedgerException.notFound("Transaction", id)));
    }

    @Transactional(readOnly = true)
    public PageResponse<StatementLine> statement(UUID accountId, int page, int size) {
        if (!accounts.existsById(accountId)) {
            throw LedgerException.notFound("Account", accountId);
        }
        return PageResponse.from(entries.statement(accountId, PageRequest.of(page, size)).map(StatementLine::from));
    }

    /**
     * Proves the books are consistent: every transaction nets to zero, all entries net to zero,
     * and every cached balance equals the sum of that account's entries.
     */
    @Transactional(readOnly = true)
    public ReconciliationReport reconcile() {
        long entryNet = entries.sumOfAllEntries();
        long balanceNet = accounts.sumOfCachedBalances();
        List<UUID> unbalanced = entries.unbalancedTransactions();
        List<UUID> drift = entries.accountsWithBalanceDrift();
        boolean healthy = entryNet == 0 && balanceNet == 0 && unbalanced.isEmpty() && drift.isEmpty();
        return new ReconciliationReport(healthy, entryNet, balanceNet, unbalanced, drift);
    }
}
