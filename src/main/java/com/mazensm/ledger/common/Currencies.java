package com.mazensm.ledger.common;

import java.util.Set;
import org.springframework.http.HttpStatus;

public final class Currencies {

    /** Must match the system accounts seeded in V2__system_accounts.sql. */
    public static final Set<String> SUPPORTED = Set.of("USD", "EUR", "GBP", "CAD", "SDG", "EGP");

    private Currencies() {}

    public static String requireSupported(String currency) {
        String normalized = currency == null ? "" : currency.trim().toUpperCase();
        if (!SUPPORTED.contains(normalized)) {
            throw new LedgerException(HttpStatus.UNPROCESSABLE_ENTITY, "unsupported-currency",
                    "Currency '" + currency + "' is not supported. Supported: " + SUPPORTED);
        }
        return normalized;
    }
}
