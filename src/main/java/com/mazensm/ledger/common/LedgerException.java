package com.mazensm.ledger.common;

import org.springframework.http.HttpStatus;

/** A business rule violation with a stable machine-readable code for API clients. */
public class LedgerException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    public LedgerException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public static LedgerException notFound(String what, Object id) {
        return new LedgerException(HttpStatus.NOT_FOUND, "not-found", what + " " + id + " not found");
    }

    public HttpStatus getStatus() { return status; }
    public String getCode() { return code; }
}
