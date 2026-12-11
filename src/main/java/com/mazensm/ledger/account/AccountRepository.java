package com.mazensm.ledger.account;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AccountRepository extends JpaRepository<Account, UUID> {

    /**
     * Locks the given accounts with SELECT ... FOR UPDATE, always in id order.
     *
     * Every transfer locks its accounts in the same global order, so two transfers going in
     * opposite directions (A to B and B to A) can never deadlock waiting on each other.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Account a where a.id in :ids order by a.id")
    List<Account> lockAllInOrder(@Param("ids") Collection<UUID> ids);

    Optional<Account> findByTypeAndCurrency(Account.Type type, String currency);

    default Account systemAccount(String currency) {
        return findByTypeAndCurrency(Account.Type.SYSTEM, currency)
                .orElseThrow(() -> new IllegalStateException("Missing system account for " + currency));
    }

    @Query("select coalesce(sum(a.balanceMinor), 0) from Account a")
    long sumOfCachedBalances();
}
