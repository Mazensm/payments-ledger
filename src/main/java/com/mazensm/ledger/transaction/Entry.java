package com.mazensm.ledger.transaction;

import com.mazensm.ledger.account.Account;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import java.time.Instant;
import org.hibernate.annotations.Immutable;

/** One line in the ledger: a signed amount applied to one account. Positive = money in. */
@Entity
@Immutable
@Table(name = "entries")
public class Entry {

    // Sequence (not IDENTITY) so Hibernate can batch inserts and always writes the parent
    // transaction row before its entries.
    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "entries_seq")
    @SequenceGenerator(name = "entries_seq", sequenceName = "entries_id_seq", allocationSize = 1)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "transaction_id", nullable = false)
    private LedgerTransaction transaction;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "account_id", nullable = false)
    private Account account;

    @Column(name = "amount_minor", nullable = false)
    private long amountMinor;

    @Column(name = "balance_after_minor", nullable = false)
    private long balanceAfterMinor;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected Entry() {
        // for JPA
    }

    Entry(LedgerTransaction transaction, Account account, long amountMinor, long balanceAfterMinor) {
        this.transaction = transaction;
        this.account = account;
        this.amountMinor = amountMinor;
        this.balanceAfterMinor = balanceAfterMinor;
        this.createdAt = transaction.getCreatedAt();
    }

    public Long getId() { return id; }
    public LedgerTransaction getTransaction() { return transaction; }
    public Account getAccount() { return account; }
    public long getAmountMinor() { return amountMinor; }
    public long getBalanceAfterMinor() { return balanceAfterMinor; }
    public Instant getCreatedAt() { return createdAt; }
}
