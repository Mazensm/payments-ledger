package com.mazensm.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.mazensm.ledger.account.Account;
import com.mazensm.ledger.account.InsufficientFundsException;
import com.mazensm.ledger.web.Dtos;
import org.junit.jupiter.api.Test;

/** Fast unit tests with no Spring context or database. */
class AccountTest {

    @Test
    void appliesSignedAmounts() {
        Account a = Account.customer("Zen", "USD");
        assertThat(a.apply(500)).isEqualTo(500);
        assertThat(a.apply(-200)).isEqualTo(300);
    }

    @Test
    void customerAccountsCannotGoNegative() {
        Account a = Account.customer("Zen", "USD");
        a.apply(100);
        assertThatThrownBy(() -> a.apply(-101)).isInstanceOf(InsufficientFundsException.class);
        assertThat(a.getBalanceMinor()).isEqualTo(100); // unchanged after a refused debit
    }

    @Test
    void overflowIsAnErrorNotAWraparound() {
        Account a = Account.customer("Zen", "USD");
        a.apply(Long.MAX_VALUE);
        assertThatThrownBy(() -> a.apply(1)).isInstanceOf(ArithmeticException.class);
    }

    @Test
    void formatsMinorUnitsPerCurrency() {
        assertThat(Dtos.format(12_345, "USD")).isEqualTo("123.45");
        assertThat(Dtos.format(-5, "EUR")).isEqualTo("-0.05");
        assertThat(Dtos.format(1_500, "JPY")).isEqualTo("1500"); // yen has no minor unit
    }
}
