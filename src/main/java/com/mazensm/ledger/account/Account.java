package com.mazensm.ledger.account;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "accounts")
public class Account {

    public enum Type { CUSTOMER, SYSTEM }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "owner_name", nullable = false)
    private String ownerName;

    @Column(nullable = false, length = 3)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Type type;

    @Column(name = "allow_negative", nullable = false)
    private boolean allowNegative;

    @Column(name = "balance_minor", nullable = false)
    private long balanceMinor;

    @Version
    private Long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Account() {
        // for JPA
    }

    public static Account customer(String ownerName, String currency) {
        Account a = new Account();
        a.ownerName = ownerName;
        a.currency = currency;
        a.type = Type.CUSTOMER;
        a.allowNegative = false;
        a.balanceMinor = 0;
        a.createdAt = Instant.now();
        return a;
    }

    /** Applies a signed amount and returns the new balance. Callers must hold a row lock. */
    public long apply(long amountMinor) {
        long next = Math.addExact(balanceMinor, amountMinor);
        if (next < 0 && !allowNegative) {
            throw new InsufficientFundsException(id, balanceMinor, -amountMinor);
        }
        balanceMinor = next;
        return next;
    }

    public UUID getId() { return id; }
    public String getOwnerName() { return ownerName; }
    public String getCurrency() { return currency; }
    public Type getType() { return type; }
    public boolean isAllowNegative() { return allowNegative; }
    public long getBalanceMinor() { return balanceMinor; }
    public Instant getCreatedAt() { return createdAt; }
}
