package com.mazensm.ledger.transaction;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TransactionRepository extends JpaRepository<LedgerTransaction, UUID> {

    @EntityGraph(attributePaths = {"entries", "entries.account"})
    @Query("select t from LedgerTransaction t where t.id = :id")
    Optional<LedgerTransaction> findWithEntries(@Param("id") UUID id);

    boolean existsByReversesId(UUID reversesId);
}
