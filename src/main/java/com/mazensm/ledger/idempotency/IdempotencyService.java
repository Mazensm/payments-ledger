package com.mazensm.ledger.idempotency;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mazensm.ledger.common.LedgerException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Makes money-moving requests safe to retry.
 *
 * Clients send an Idempotency-Key header. The first request with a key runs the operation and
 * stores the response in the same database transaction as the money movement, so either both
 * are committed or neither is. Later requests with the same key and body get the stored
 * response back instead of moving money again. Reusing a key with a different body is an error.
 *
 * If two requests with the same key race, both run, but only one can insert the key (primary
 * key). The loser's whole transaction, including its transfer, rolls back, and it replays the
 * winner's response. Result: exactly one transfer, and both callers see the same answer.
 */
@Service
public class IdempotencyService {

    public static final String REPLAYED_HEADER = "Idempotency-Replayed";
    private static final Pattern KEY_FORMAT = Pattern.compile("^[A-Za-z0-9_\\-:.]{8,128}$");

    private final IdempotencyRepository records;
    private final TransactionTemplate transactions;
    private final ObjectMapper mapper;

    public IdempotencyService(IdempotencyRepository records, TransactionTemplate transactions, ObjectMapper mapper) {
        this.records = records;
        this.transactions = transactions;
        this.mapper = mapper;
    }

    public <T> ResponseEntity<T> execute(String key, Object request, Class<T> responseType,
                                         HttpStatus successStatus, Supplier<T> operation) {
        if (key == null || !KEY_FORMAT.matcher(key).matches()) {
            throw new LedgerException(HttpStatus.BAD_REQUEST, "invalid-idempotency-key",
                    "Idempotency-Key must be 8-128 characters of letters, digits, '-', '_', ':' or '.'");
        }
        String requestHash = sha256(toJson(request));
        try {
            return transactions.execute(status -> {
                Optional<IdempotencyRecord> existing = records.findById(key);
                if (existing.isPresent()) {
                    return replay(existing.get(), requestHash, responseType);
                }
                T body = operation.get();
                records.saveAndFlush(new IdempotencyRecord(key, requestHash, successStatus.value(), toJson(body)));
                return ResponseEntity.status(successStatus).header(REPLAYED_HEADER, "false").body(body);
            });
        } catch (DataIntegrityViolationException e) {
            // Lost the race for this key: replay the winner. Any other constraint violation is rethrown.
            Optional<IdempotencyRecord> winner = transactions.execute(status -> records.findById(key));
            if (winner == null || winner.isEmpty()) {
                throw e;
            }
            return replay(winner.get(), requestHash, responseType);
        }
    }

    private <T> ResponseEntity<T> replay(IdempotencyRecord record, String requestHash, Class<T> type) {
        if (!record.getRequestHash().equals(requestHash)) {
            throw new LedgerException(HttpStatus.UNPROCESSABLE_ENTITY, "idempotency-key-reused",
                    "This Idempotency-Key was already used with a different request body");
        }
        try {
            T body = mapper.readValue(record.getResponseBody(), type);
            return ResponseEntity.status(record.getResponseStatus()).header(REPLAYED_HEADER, "true").body(body);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Stored idempotent response is unreadable", e);
        }
    }

    private String toJson(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    static String sha256(String input) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
