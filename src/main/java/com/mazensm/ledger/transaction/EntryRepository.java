package com.mazensm.ledger.transaction;

import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface EntryRepository extends JpaRepository<Entry, Long> {

    @EntityGraph(attributePaths = {"transaction"})
    @Query(value = "select e from Entry e where e.account.id = :accountId order by e.id desc",
           countQuery = "select count(e) from Entry e where e.account.id = :accountId")
    Page<Entry> statement(@Param("accountId") UUID accountId, Pageable pageable);

    @Query("select coalesce(sum(e.amountMinor), 0) from Entry e")
    long sumOfAllEntries();

    /** Accounts whose cached balance disagrees with the sum of their entries. Should always be empty. */
    @Query(value = """
            select a.id from accounts a
            left join entries e on e.account_id = a.id
            group by a.id, a.balance_minor
            having a.balance_minor <> coalesce(sum(e.amount_minor), 0)
            """, nativeQuery = true)
    List<UUID> accountsWithBalanceDrift();

    /** Transactions whose entries don't sum to zero. Should always be empty. */
    @Query(value = """
            select transaction_id from entries
            group by transaction_id
            having sum(amount_minor) <> 0
            """, nativeQuery = true)
    List<UUID> unbalancedTransactions();
}
