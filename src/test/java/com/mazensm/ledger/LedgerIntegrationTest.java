package com.mazensm.ledger;

import static org.assertj.core.api.Assertions.assertThat;

import com.mazensm.ledger.web.Dtos.AccountResponse;
import com.mazensm.ledger.web.Dtos.PageResponse;
import com.mazensm.ledger.web.Dtos.ReconciliationReport;
import com.mazensm.ledger.web.Dtos.StatementLine;
import com.mazensm.ledger.web.Dtos.TransactionResponse;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * End-to-end tests over real HTTP against a real Postgres.
 *
 * Locally a throwaway Postgres is started with Testcontainers. In CI the workflow provides a
 * Postgres service container and sets TEST_DATABASE_URL instead.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LedgerIntegrationTest {

    static final String CI_DATABASE_URL = System.getenv("TEST_DATABASE_URL");
    static PostgreSQLContainer<?> postgres;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        if (CI_DATABASE_URL != null) {
            registry.add("spring.datasource.url", () -> CI_DATABASE_URL);
            registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("TEST_DATABASE_USER", "ledger"));
            registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("TEST_DATABASE_PASSWORD", "ledger"));
            return;
        }
        if (postgres == null) {
            postgres = new PostgreSQLContainer<>("postgres:16-alpine");
            postgres.start();
        }
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired
    TestRestTemplate http;

    @AfterEach
    void booksAlwaysBalance() {
        ReconciliationReport report = http.getForObject("/api/admin/reconciliation", ReconciliationReport.class);
        assertThat(report.healthy()).as("reconciliation after test: %s", report).isTrue();
    }

    // ---------------------------------------------------------------- helpers

    AccountResponse open(String owner, String currency) {
        var res = http.postForEntity("/api/accounts", Map.of("ownerName", owner, "currency", currency), AccountResponse.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return res.getBody();
    }

    long balance(UUID id) {
        return http.getForObject("/api/accounts/" + id, AccountResponse.class).balanceMinor();
    }

    <T> ResponseEntity<T> post(String path, Object body, String key, Class<T> type) {
        HttpHeaders headers = new HttpHeaders();
        if (key != null) headers.set("Idempotency-Key", key);
        return http.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers), type);
    }

    ResponseEntity<TransactionResponse> deposit(UUID account, long amount) {
        return post("/api/accounts/" + account + "/deposits", Map.of("amountMinor", amount), "dep-" + UUID.randomUUID(), TransactionResponse.class);
    }

    ResponseEntity<Map> transfer(UUID from, UUID to, long amount, String key) {
        return post("/api/transfers", Map.of("fromAccountId", from, "toAccountId", to, "amountMinor", amount), key, Map.class);
    }

    // ---------------------------------------------------------------- tests

    @Test
    void depositTransferAndStatement() {
        UUID alice = open("Alice", "USD").id();
        UUID bob = open("Bob", "USD").id();

        assertThat(deposit(alice, 10_000).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        var res = transfer(alice, bob, 2_550, "t-" + UUID.randomUUID());
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        assertThat(balance(alice)).isEqualTo(7_450);
        assertThat(balance(bob)).isEqualTo(2_550);
        assertThat(http.getForObject("/api/accounts/" + alice, AccountResponse.class).balance()).isEqualTo("74.50");

        PageResponse<StatementLine> statement = http.exchange("/api/accounts/" + alice + "/statement", HttpMethod.GET, null,
                new ParameterizedTypeReference<PageResponse<StatementLine>>() {}).getBody();
        assertThat(statement.items()).extracting(StatementLine::amountMinor).containsExactly(-2_550L, 10_000L);
        assertThat(statement.items()).extracting(StatementLine::balanceAfterMinor).containsExactly(7_450L, 10_000L);
    }

    @Test
    void overdraftIsRejectedAndNothingIsWritten() {
        UUID alice = open("Alice", "USD").id();
        UUID bob = open("Bob", "USD").id();
        deposit(alice, 1_000);

        ResponseEntity<Map> res = transfer(alice, bob, 1_001, "t-" + UUID.randomUUID());
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(res.getBody().get("code")).isEqualTo("insufficient-funds");
        assertThat(balance(alice)).isEqualTo(1_000);
        assertThat(balance(bob)).isZero();
    }

    @Test
    void rejectsCurrencyMismatchSameAccountAndBadInput() {
        UUID usd = open("Alice", "USD").id();
        UUID eur = open("Bob", "EUR").id();
        deposit(usd, 500);

        assertThat(transfer(usd, eur, 100, "t-" + UUID.randomUUID()).getBody().get("code")).isEqualTo("currency-mismatch");
        assertThat(transfer(usd, usd, 100, "t-" + UUID.randomUUID()).getBody().get("code")).isEqualTo("same-account");
        assertThat(transfer(usd, eur, -5, "t-" + UUID.randomUUID()).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(transfer(usd, UUID.randomUUID(), 100, "t-" + UUID.randomUUID()).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(transfer(usd, eur, 100, null).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST); // no Idempotency-Key
        assertThat(http.postForEntity("/api/accounts", Map.of("ownerName", "X", "currency", "BTC"), Map.class)
                .getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    }

    @Test
    void retriesWithTheSameKeyMoveMoneyOnce() {
        UUID alice = open("Alice", "USD").id();
        UUID bob = open("Bob", "USD").id();
        deposit(alice, 5_000);
        String key = "retry-" + UUID.randomUUID();

        ResponseEntity<Map> first = transfer(alice, bob, 1_000, key);
        ResponseEntity<Map> second = transfer(alice, bob, 1_000, key);

        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(second.getHeaders().getFirst("Idempotency-Replayed")).isEqualTo("true");
        assertThat(second.getBody().get("id")).isEqualTo(first.getBody().get("id"));
        assertThat(balance(alice)).isEqualTo(4_000);

        // Same key, different request: refused rather than silently ignored.
        ResponseEntity<Map> reused = transfer(alice, bob, 9, key);
        assertThat(reused.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(reused.getBody().get("code")).isEqualTo("idempotency-key-reused");
    }

    @Test
    void concurrentRetriesWithOneKeyStillMoveMoneyOnce() throws Exception {
        UUID alice = open("Alice", "USD").id();
        UUID bob = open("Bob", "USD").id();
        deposit(alice, 5_000);
        String key = "race-" + UUID.randomUUID();

        List<ResponseEntity<Map>> responses = runConcurrently(12, i -> () -> transfer(alice, bob, 700, key));

        assertThat(responses).allSatisfy(r -> assertThat(r.getStatusCode()).isEqualTo(HttpStatus.CREATED));
        Set<Object> ids = new HashSet<>();
        responses.forEach(r -> ids.add(r.getBody().get("id")));
        assertThat(ids).hasSize(1);
        assertThat(balance(alice)).isEqualTo(4_300);
        assertThat(balance(bob)).isEqualTo(700);
    }

    @Test
    void heavyConcurrentTransfersNeverOverdraftDeadlockOrLoseMoney() throws Exception {
        List<UUID> accounts = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            UUID id = open("Account " + i, "USD").id();
            deposit(id, 1_000);
            accounts.add(id);
        }
        Random random = new Random(42);
        List<long[]> plan = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            int from = random.nextInt(4);
            int to = (from + 1 + random.nextInt(3)) % 4;
            plan.add(new long[] {from, to, 1 + random.nextInt(400)});
        }

        List<ResponseEntity<Map>> responses = runConcurrently(plan.size(), i -> () -> {
            long[] p = plan.get(i);
            return transfer(accounts.get((int) p[0]), accounts.get((int) p[1]), p[2], "load-" + i + "-" + UUID.randomUUID());
        });

        // Every request either succeeded or was cleanly refused for insufficient funds:
        // no deadlocks, no 500s, no lost updates.
        assertThat(responses).allSatisfy(r ->
                assertThat(r.getStatusCode()).isIn(HttpStatus.CREATED, HttpStatus.UNPROCESSABLE_ENTITY));
        assertThat(responses).anySatisfy(r -> assertThat(r.getStatusCode()).isEqualTo(HttpStatus.CREATED));

        long total = 0;
        for (UUID id : accounts) {
            long b = balance(id);
            assertThat(b).isNotNegative();
            total += b;
        }
        assertThat(total).isEqualTo(4_000); // money only moved, never created or destroyed
    }

    @Test
    void reversalUndoesATransferOnlyOnce() {
        UUID alice = open("Alice", "USD").id();
        UUID bob = open("Bob", "USD").id();
        deposit(alice, 3_000);
        String txId = (String) transfer(alice, bob, 1_200, "t-" + UUID.randomUUID()).getBody().get("id");

        var reversal = post("/api/transactions/" + txId + "/reversal", Map.of("reason", "Customer dispute"),
                "rev-" + UUID.randomUUID(), TransactionResponse.class);
        assertThat(reversal.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(reversal.getBody().reversesId().toString()).isEqualTo(txId);
        assertThat(balance(alice)).isEqualTo(3_000);
        assertThat(balance(bob)).isZero();

        var again = post("/api/transactions/" + txId + "/reversal", Map.of(), "rev-" + UUID.randomUUID(), Map.class);
        assertThat(again.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(again.getBody().get("code")).isEqualTo("already-reversed");

        var original = http.getForObject("/api/transactions/" + txId, TransactionResponse.class);
        assertThat(original.entries()).hasSize(2); // history is preserved, not edited
    }

    @Test
    void cannotReverseIfTheMoneyWasAlreadySpent() {
        UUID alice = open("Alice", "USD").id();
        UUID bob = open("Bob", "USD").id();
        deposit(alice, 1_000);
        String txId = (String) transfer(alice, bob, 1_000, "t-" + UUID.randomUUID()).getBody().get("id");
        post("/api/accounts/" + bob + "/withdrawals", Map.of("amountMinor", 1_000), "wd-" + UUID.randomUUID(), Map.class);

        var reversal = post("/api/transactions/" + txId + "/reversal", null, "rev-" + UUID.randomUUID(), Map.class);
        assertThat(reversal.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(reversal.getBody().get("code")).isEqualTo("insufficient-funds");
    }

    // ---------------------------------------------------------------- concurrency helper

    interface TaskFactory<T> {
        Callable<T> create(int index);
    }

    static <T> List<T> runConcurrently(int count, TaskFactory<T> factory) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(16);
        try {
            List<Future<T>> futures = new ArrayList<>();
            for (int i = 0; i < count; i++) futures.add(pool.submit(factory.create(i)));
            List<T> results = new ArrayList<>();
            for (Future<T> f : futures) results.add(f.get());
            return results;
        } finally {
            pool.shutdownNow();
        }
    }
}
