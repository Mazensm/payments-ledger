package com.mazensm.ledger.transaction;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.hibernate.annotations.Immutable;

/**
 * A balanced set of entries that happened atomically. The entries of every transaction
 * sum to exactly zero: money is never created or destroyed, only moved.
 */
@Entity
@Immutable
@Table(name = "ledger_transactions")
public class LedgerTransaction {

    public enum Kind { DEPOSIT, WITHDRAWAL, TRANSFER, REVERSAL }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Kind kind;

    private String description;

    @Column(name = "reverses_id")
    private UUID reversesId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @OneToMany(mappedBy = "transaction", cascade = CascadeType.PERSIST)
    @OrderBy("id")
    private List<Entry> entries = new ArrayList<>();

    protected LedgerTransaction() {
        // for JPA
    }

    LedgerTransaction(Kind kind, String description, UUID reversesId) {
        this.kind = kind;
        this.description = description;
        this.reversesId = reversesId;
        this.createdAt = Instant.now();
    }

    void addEntry(Entry entry) {
        entries.add(entry);
    }

    /** Sum of all entries. Always zero for a valid transaction. */
    long net() {
        return entries.stream().mapToLong(Entry::getAmountMinor).sum();
    }

    public UUID getId() { return id; }
    public Kind getKind() { return kind; }
    public String getDescription() { return description; }
    public UUID getReversesId() { return reversesId; }
    public Instant getCreatedAt() { return createdAt; }
    public List<Entry> getEntries() { return Collections.unmodifiableList(entries); }
}
