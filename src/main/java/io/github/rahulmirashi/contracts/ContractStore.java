package io.github.rahulmirashi.contracts;

import io.github.rahulmirashi.contracts.v1.*;
import io.grpc.Status;
import org.postgresql.ds.PGSimpleDataSource;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.time.LocalDate;
import java.util.UUID;
import java.util.stream.Collectors;

final class ContractStore {
    private final DataSource db;

    static ContractStore fromEnvironment() throws IOException, SQLException {
        String url = System.getenv("CONTRACT_DB_URL");
        if (url == null || url.isBlank()) return null;
        var source = new PGSimpleDataSource();
        source.setURL(url);
        source.setUser(System.getenv("CONTRACT_DB_USER"));
        source.setPassword(System.getenv("CONTRACT_DB_PASSWORD"));
        source.setConnectTimeout(5);
        source.setSocketTimeout(15);
        return new ContractStore(source);
    }

    private ContractStore(DataSource db) throws IOException, SQLException {
        this.db = db;
        try (var file = ContractStore.class.getResourceAsStream("/db/schema.sql");
             var connection = db.getConnection(); var statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            statement.execute(new String(file.readAllBytes(), StandardCharsets.UTF_8));
            connection.commit();
        }
    }

    com.google.gson.JsonObject dashboard() throws SQLException {
        // Only the latest version per contract is counted. Load older terms through GetContract.
        String sql = """
                SELECT json_build_object(
                    'contracts', coalesce((
                        SELECT json_agg(v ORDER BY v.created_at DESC)
                        FROM (
                            SELECT DISTINCT ON (contract_id) contract_id, version, partner_name,
                                   revenue_share_bps, currency, start_date, end_date, payment_frequency,
                                   created_at, coalesce(decision, 'PENDING') AS decision
                            FROM contracts.contract_versions LEFT JOIN contracts.reviews USING (contract_id, version)
                            ORDER BY contract_id, version DESC
                        ) v
                    ), '[]'),
                    'usage', coalesce((
                        SELECT json_agg(u ORDER BY u.started_at DESC)
                        FROM (
                            SELECT started_at, model, outcome, grpc_code, total_tokens, prompt_tokens,
                                   candidate_tokens, thinking_tokens, attempts_with_totals, attempt_count,
                                   retries, latency_ms, estimated_free_tier_usd, estimated_reference_usd
                            FROM contracts.extraction_usage
                            ORDER BY started_at DESC LIMIT 500
                        ) u
                    ), '[]')
                )
                """;
        try (var connection = db.getConnection(); var query = connection.prepareStatement(sql);
             var row = query.executeQuery()) {
            row.next();
            return com.google.gson.JsonParser.parseString(row.getString(1)).getAsJsonObject();
        }
    }

    void recordExtraction(ExtractionAudit audit) throws SQLException {
        long elapsed = audit.elapsedMillis();
        transaction(c -> {
            try (var s = c.prepareStatement("""
                    INSERT INTO contracts.extraction_audit
                      (extraction_id, started_at, model, latency_ms, attempt_count, outcome, grpc_code,
                       evidence_count, violation_count, input_usd_per_million, output_usd_per_million)
                    SELECT ?, ?, ?, ?, ?, ?, ?, ?, ?, r.input_usd_per_million, r.output_usd_per_million
                    FROM (VALUES (1)) AS seed(n)
                    LEFT JOIN contracts.ai_reference_rates r ON r.model = ?
                    """)) {
                s.setObject(1, audit.id);
                s.setObject(2, audit.started);
                s.setString(3, audit.model);
                s.setLong(4, elapsed);
                s.setInt(5, audit.attempts.size());
                s.setString(6, audit.outcome);
                s.setString(7, audit.code.name());
                s.setObject(8, audit.evidence);
                s.setObject(9, audit.violations);
                s.setString(10, audit.model);
                s.executeUpdate();
            }
            try (var s = c.prepareStatement("""
                    INSERT INTO contracts.gemini_attempts
                      (extraction_id, attempt_no, latency_ms, http_status, prompt_tokens,
                       candidate_tokens, thinking_tokens, cached_tokens, total_tokens)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """)) {
                int index = 0;
                for (var attempt : audit.attempts) {
                    s.setObject(1, audit.id);
                    s.setInt(2, ++index);
                    s.setLong(3, attempt.latency);
                    s.setObject(4, attempt.status);
                    s.setObject(5, attempt.prompt);
                    s.setObject(6, attempt.candidates);
                    s.setObject(7, attempt.thinking);
                    s.setObject(8, attempt.cached);
                    s.setObject(9, attempt.total);
                    s.addBatch();
                }
                s.executeBatch();
            }
            return null;
        });
    }

    StoredContract create(ContractTerms terms) throws SQLException {
        return insert(UUID.randomUUID(), 0, terms);
    }

    StoredContract revise(RevisionRequest request) throws SQLException {
        var base = request.getBase();
        requireVersion(base);
        return insert(id(base), base.getVersion(), request.getTerms());
    }

    private StoredContract insert(UUID id, int base, ContractTerms terms) throws SQLException {
        var check = TermsValidator.validate(terms);
        if (!check.getValid() || terms.getPartnerName().contains("\0")) {
            throw Status.INVALID_ARGUMENT.withDescription(check.getValid() ? "Invalid partner_name" :
                    check.getViolationsList().stream().map(v -> v.getField() + ": " + v.getMessage())
                            .collect(Collectors.joining(" "))).asRuntimeException();
        }
        // Only create can start at zero. A competing writer cannot claim the same next version.
        String sql = """
                INSERT INTO contracts.contract_versions
                  (contract_id, version, partner_name, revenue_share_bps, currency, start_date, end_date, payment_frequency)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (contract_id, version) DO NOTHING
                """;
        return transaction(c -> {
            if (base > 0) read(c, id, base);
            try (var s = c.prepareStatement(sql)) {
                s.setObject(1, id);
                s.setInt(2, base + 1);
                s.setString(3, terms.getPartnerName());
                s.setInt(4, terms.getRevenueShareBps());
                s.setString(5, terms.getCurrency());
                s.setObject(6, LocalDate.parse(terms.getStartDate()));
                s.setObject(7, LocalDate.parse(terms.getEndDate()));
                s.setString(8, terms.getPaymentFrequency() == PaymentFrequency.PAYMENT_FREQUENCY_MONTHLY
                        ? "MONTHLY" : "QUARTERLY");
                if (s.executeUpdate() == 0) {
                    throw Status.ABORTED.withDescription("Load the latest version before editing.").asRuntimeException();
                }
            }
            return read(c, id, base + 1);
        });
    }

    StoredContract review(ReviewRequest request) throws SQLException {
        requireVersion(request.getKey());
        UUID id = id(request.getKey());
        int version = request.getKey().getVersion();
        if (request.getReviewer().isBlank() || request.getReviewer().contains("\0")
                || (request.getDecision() != ReviewDecision.APPROVED && request.getDecision() != ReviewDecision.REJECTED)) {
            throw Status.INVALID_ARGUMENT.withDescription("Provide a reviewer and APPROVED or REJECTED.").asRuntimeException();
        }
        return transaction(c -> {
            read(c, id, version);
            try (var s = c.prepareStatement("""
                    INSERT INTO contracts.reviews (contract_id, version, decision, reviewer)
                    VALUES (?, ?, ?, ?) ON CONFLICT (contract_id, version) DO NOTHING
                    """)) {
                s.setObject(1, id);
                s.setInt(2, version);
                s.setString(3, request.getDecision().name());
                s.setString(4, request.getReviewer());
                if (s.executeUpdate() == 0) {
                    throw Status.ALREADY_EXISTS.withDescription("Version already reviewed.").asRuntimeException();
                }
            }
            return read(c, id, version);
        });
    }

    StoredContract get(ContractKey key) throws SQLException {
        UUID id = id(key);
        try (var c = db.getConnection()) {
            return read(c, id, key.getVersion());
        }
    }

    private StoredContract read(Connection c, UUID id, int version) throws SQLException {
        String sql = """
                SELECT v.*, r.decision, r.reviewer, r.reviewed_at
                FROM contracts.contract_versions v
                LEFT JOIN contracts.reviews r USING (contract_id, version)
                WHERE v.contract_id = ? AND (? = 0 OR v.version = ?)
                ORDER BY v.version DESC LIMIT 1
                """;
        try (var s = c.prepareStatement(sql)) {
            s.setObject(1, id);
            s.setInt(2, version);
            s.setInt(3, version);
            try (var row = s.executeQuery()) {
                if (!row.next()) throw Status.NOT_FOUND.withDescription("Contract version not found.").asRuntimeException();
                var terms = ContractTerms.newBuilder()
                        .setPartnerName(row.getString("partner_name"))
                        .setRevenueShareBps(row.getInt("revenue_share_bps"))
                        .setCurrency(row.getString("currency"))
                        .setStartDate(row.getObject("start_date", LocalDate.class).toString())
                        .setEndDate(row.getObject("end_date", LocalDate.class).toString())
                        .setPaymentFrequency(PaymentFrequency.valueOf("PAYMENT_FREQUENCY_" + row.getString("payment_frequency")));
                var result = StoredContract.newBuilder().setTerms(terms)
                        .setKey(ContractKey.newBuilder().setContractId(id.toString()).setVersion(row.getInt("version")))
                        .setCreatedAt(row.getTimestamp("created_at").toInstant().toString());
                if (row.getString("decision") != null) {
                    result.setDecision(ReviewDecision.valueOf(row.getString("decision")))
                            .setReviewer(row.getString("reviewer"))
                            .setReviewedAt(row.getTimestamp("reviewed_at").toInstant().toString());
                }
                return result.build();
            }
        }
    }

    private static UUID id(ContractKey key) {
        try {
            var id = UUID.fromString(key.getContractId());
            if (key.getVersion() >= 0 && id.toString().equalsIgnoreCase(key.getContractId())) return id;
        } catch (IllegalArgumentException ignored) {
            // Return a stable API error for malformed UUIDs.
        }
        throw Status.INVALID_ARGUMENT.withDescription("Invalid contract ID or version.").asRuntimeException();
    }

    private static void requireVersion(ContractKey key) {
        if (key.getVersion() <= 0) {
            throw Status.INVALID_ARGUMENT.withDescription("Specify a positive version.").asRuntimeException();
        }
    }

    private interface Write<T> {
        T run(Connection connection) throws SQLException;
    }

    private <T> T transaction(Write<T> write) throws SQLException {
        try (var c = db.getConnection()) {
            c.setAutoCommit(false);
            try {
                var result = write.run(c);
                c.commit();
                return result;
            } catch (SQLException | RuntimeException error) {
                c.rollback();
                throw error;
            }
        }
    }
}
