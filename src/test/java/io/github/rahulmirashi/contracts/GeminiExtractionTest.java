package io.github.rahulmirashi.contracts;

import com.google.gson.*;
import com.sun.net.httpserver.HttpServer;
import io.github.rahulmirashi.contracts.v1.*;
import io.grpc.*;
import org.junit.jupiter.api.*;
import java.net.*;
import java.sql.DriverManager;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;

class GeminiExtractionTest {
    private static final String ONE = "Partner: Example Music. Valid 1 January 2026 to 2026-12-31.";
    private static final String TWO = "Share: 65.25% in USD, payable monthly.";
    private static final String FIELDS = """
            {
              "partner_name":{"value":"Example Music","page":1,"quote":"Partner: Example Music."},
              "start_date":{"value":"1 January 2026","page":1,"quote":"Valid 1 January 2026"},
              "end_date":{"value":"2026-12-31","page":1,"quote":"to 2026-12-31."},
              "currency":{"value":"USD","page":3,"quote":"in USD"},
              "payment_frequency":{"value":"monthly","page":3,"quote":"payable monthly."},
              "revenue_share_percent":{"value":"65.25%","page":3,"quote":"Share: 65.25%"}
            }
            """;
    private HttpServer provider;
    private Server server;
    private ManagedChannel channel;
    private ContractServiceGrpc.ContractServiceBlockingStub client;
    private PdfRequest request;
    private volatile String sent, header;
    private volatile String response;
    private final java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
    private volatile int transientFailures;
    private volatile int status = 200;

    private void reply(String fields) {
        response = GeminiClient.JSON.toJson(Map.of("candidates", List.of(Map.of("finishReason", "STOP",
                "content", Map.of("parts", List.of(Map.of("text", fields)))))));
    }

    private void start(boolean configured) throws Exception {
        start(configured, GeminiClient.DEFAULT_MODEL);
    }

    private void start(boolean configured, String model) throws Exception {
        start(configured, model, null);
    }

    private void start(boolean configured, String model, ContractStore store) throws Exception {
        request = PdfRequest.newBuilder().setPdf(PdfIngestorTest.pdf(false, ONE, null, TWO)).build();
        provider = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        provider.createContext("/generate", exchange -> {
            try (exchange) {
                sent = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                header = exchange.getRequestHeaders().getFirst("x-goog-api-key");
                boolean overloaded = calls.incrementAndGet() <= transientFailures;
                byte[] data = (overloaded ? "{}" : response).getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(overloaded ? 503 : status, data.length);
                exchange.getResponseBody().write(data);
            }
        });
        provider.start();
        reply(FIELDS);
        var uri = URI.create("http://127.0.0.1:" + provider.getAddress().getPort() + "/generate");
        server = ContractServer.start(0, store, configured ? new GeminiClient("test-only", model, uri) : null);
        channel = ManagedChannelBuilder.forAddress("127.0.0.1", server.getPort()).usePlaintext().build();
        client = ContractServiceGrpc.newBlockingStub(channel).withDeadlineAfter(15, TimeUnit.SECONDS);
    }

    @AfterEach void close() {
        if (channel != null) channel.shutdownNow();
        if (server != null) server.shutdownNow();
        if (provider != null) provider.stop(0);
    }

    @Test void extractsAndCitesThroughGrpcAndHttp() throws Exception {
        start(true);
        java.nio.file.Files.write(java.nio.file.Path.of("target", "gemini-demo.pdf"), request.getPdf().toByteArray());
        assertEquals(3, client.ingestPdf(request).getPagesCount());
        assertNull(sent);
        var draft = client.extractTerms(request);
        assertEquals("test-only", header);
        assertFalse(sent.contains("test-only"));
        var body = JsonParser.parseString(sent).getAsJsonObject();
        assertTrue(body.getAsJsonObject("generationConfig").has("responseJsonSchema"));
        assertEquals("gemini-3.5-flash", draft.getModel());
        assertTrue(sent.contains(TWO));
        checkSyntheticDraft(draft);
    }

    @Test void lowThinkingKeepsFullSchema() throws Exception {
        start(true);
        checkSyntheticDraft(client.extractTerms(request));
        var config = JsonParser.parseString(sent).getAsJsonObject().getAsJsonObject("generationConfig");
        assertEquals("LOW", config.getAsJsonObject("thinkingConfig").get("thinkingLevel").getAsString());
        assertEquals(6, config.getAsJsonObject("responseJsonSchema").getAsJsonArray("required").size());
    }

    @Test void modelOverrideUsesProviderThinkingDefault() throws Exception {
        start(true, "gemini-other");
        assertEquals("gemini-other", client.extractTerms(request).getModel());
        var config = JsonParser.parseString(sent).getAsJsonObject().getAsJsonObject("generationConfig");
        assertFalse(config.has("thinkingConfig"));
        assertTrue(config.has("responseJsonSchema"));
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named = "liveGemini", matches = "true")
    void liveSyntheticExtraction() throws Exception {
        var gemini = GeminiClient.fromEnvironment();
        assertNotNull(gemini, "GEMINI_API_KEY must be set in this session");
        var store = Boolean.parseBoolean(System.getenv("CONTRACT_DB_TEST")) ? ContractStore.fromEnvironment() : null;
        server = ContractServer.start(0, store, gemini);
        channel = ManagedChannelBuilder.forAddress("127.0.0.1", server.getPort()).usePlaintext().build();
        var pdf = PdfRequest.newBuilder().setPdf(PdfIngestorTest.pdf(false, ONE, null, TWO)).build();
        var draft = ContractServiceGrpc.newBlockingStub(channel).withDeadlineAfter(135, TimeUnit.SECONDS)
                .extractTerms(pdf);
        checkSyntheticDraft(draft);
        System.out.println("PASS " + gemini.model + ": six validated terms with evidence on pages 1 and 3");
    }

    private static void checkSyntheticDraft(ContractDraft draft) {
        var terms = draft.getProposedTerms();
        assertEquals("Example Music", terms.getPartnerName());
        assertEquals("USD", terms.getCurrency());
        assertEquals("2026-12-31", terms.getEndDate());
        assertEquals(PaymentFrequency.PAYMENT_FREQUENCY_MONTHLY, terms.getPaymentFrequency());
        assertEquals(6525, draft.getProposedTerms().getRevenueShareBps());
        assertEquals("2026-01-01", draft.getProposedTerms().getStartDate());
        assertEquals(6, draft.getEvidenceCount());
        var pages = Map.of("partner_name", 1, "start_date", 1, "end_date", 1,
                "revenue_share_bps", 3, "currency", 3, "payment_frequency", 3);
        assertEquals(pages, draft.getEvidenceList().stream().collect(java.util.stream.Collectors.toMap(
                FieldEvidence::getField, FieldEvidence::getPageNumber)));
        assertTrue(draft.getValidation().getValid());
    }

    @Test void dropsMissingOrUnsupportedTerms() throws Exception {
        start(true);
        var fields = JsonParser.parseString(FIELDS).getAsJsonObject();
        fields.add("currency", JsonNull.INSTANCE);
        fields.getAsJsonObject("payment_frequency").addProperty("page", 2);
        fields.getAsJsonObject("partner_name").addProperty("quote", "Invented");
        fields.getAsJsonObject("revenue_share_percent").addProperty("value", "5.25%");
        reply(fields.toString());
        var draft = client.extractTerms(request);
        assertFalse(draft.getProposedTerms().hasRevenueShareBps());
        assertEquals(2, draft.getEvidenceCount());
        assertEquals(4, draft.getValidation().getViolationsCount());
    }

    @Test void invalidPdfNeverLeavesServer() throws Exception {
        start(true);
        assertEquals(Status.Code.INVALID_ARGUMENT, assertThrows(StatusRuntimeException.class,
                () -> client.extractTerms(PdfRequest.getDefaultInstance())).getStatus().getCode());
        assertNull(sent);
    }

    @Test void disabledWithoutCredentials() throws Exception {
        start(false);
        failure(Status.Code.FAILED_PRECONDITION);
        assertNull(sent);
    }

    @Test void rejectsTruncatedAndMalformedOutput() throws Exception {
        start(true);
        reply("bad json");
        failure(Status.Code.DATA_LOSS);
        reply("{}");
        failure(Status.Code.DATA_LOSS);
        reply(FIELDS);
        response = response.replace("STOP", "MAX_TOKENS");
        failure(Status.Code.DATA_LOSS);
    }

    @Test void mapsFailuresWithoutEchoingProviderData() throws Exception {
        start(true);
        response = "sensitive provider message";
        status = 429;
        failure(Status.Code.RESOURCE_EXHAUSTED);
        assertEquals(1, calls.get());
        status = 503;
        failure(Status.Code.UNAVAILABLE);
        assertEquals(4, calls.get());
    }

    @Test void recoversFromTemporaryOverload() throws Exception {
        start(true);
        transientFailures = 1;
        assertTrue(client.extractTerms(request).getValidation().getValid());
        assertEquals(2, calls.get());
    }

    private void usage(String json) {
        var root = JsonParser.parseString(response).getAsJsonObject();
        root.add("usageMetadata", JsonParser.parseString(json));
        response = root.toString();
    }

    @Test void malformedUsageDoesNotRejectValidTerms() throws Exception {
        start(true);
        usage("""
                {"promptTokenCount":-1,"totalTokenCount":"bad","thoughtsTokenCount":99999999999}
                """);
        checkSyntheticDraft(client.extractTerms(request));
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "CONTRACT_DB_TEST", matches = "true")
    void persistsUsageOutcomesAndAttempts() throws Exception {
        var model = "gemini-test-" + UUID.randomUUID();
        var store = ContractStore.fromEnvironment();
        assertNotNull(store);
        start(true, model, store);
        try (var db = DriverManager.getConnection(System.getenv("CONTRACT_DB_URL"),
                System.getenv("CONTRACT_DB_USER"), System.getenv("CONTRACT_DB_PASSWORD"));
             var rate = db.prepareStatement("INSERT INTO contracts.ai_reference_rates VALUES (?, 1.25, 4)");
             var remove = db.prepareStatement("DELETE FROM contracts.ai_reference_rates WHERE model = ?");
             var query = db.prepareStatement("""
                     SELECT * FROM contracts.extraction_usage WHERE model = ? ORDER BY started_at
                     """)) {
            rate.setString(1, model);
            rate.executeUpdate();
            try {
                usage("""
                        {"promptTokenCount":100,"candidatesTokenCount":20,"thoughtsTokenCount":5,"totalTokenCount":125}
                        """);
                checkSyntheticDraft(client.extractTerms(request));
            } finally {
                remove.setString(1, model);
                remove.executeUpdate();
            }

            var incomplete = JsonParser.parseString(FIELDS).getAsJsonObject();
            incomplete.add("currency", JsonNull.INSTANCE);
            reply(incomplete.toString());
            assertFalse(client.extractTerms(request).getValidation().getValid());

            reply("bad json");
            usage("""
                    {"promptTokenCount":7,"candidatesTokenCount":1,"totalTokenCount":8}
                    """);
            failure(Status.Code.DATA_LOSS);
            status = 429;
            response = "sensitive provider message";
            failure(Status.Code.RESOURCE_EXHAUSTED);
            assertThrows(StatusRuntimeException.class, () -> client.extractTerms(PdfRequest.getDefaultInstance()));

            status = 200;
            transientFailures = calls.get() + 1;
            reply(FIELDS);
            usage("""
                    {"promptTokenCount":3,"candidatesTokenCount":2,"totalTokenCount":5}
                    """);
            checkSyntheticDraft(client.extractTerms(request));

            query.setString(1, model);
            try (var rows = query.executeQuery()) {
                assertTrue(rows.next());
                assertEquals("VALID", rows.getString("outcome"));
                assertEquals(6, rows.getInt("evidence_count"));
                assertEquals(125, rows.getInt("total_tokens"));
                assertEquals(5, rows.getInt("thinking_tokens"));
                assertEquals(0, rows.getBigDecimal("estimated_free_tier_usd").signum());
                assertEquals(0, rows.getBigDecimal("estimated_reference_usd")
                        .compareTo(new java.math.BigDecimal("0.000225")));
                assertTrue(rows.next());
                assertEquals("NEEDS_REVIEW", rows.getString("outcome"));
                assertTrue(rows.getInt("violation_count") > 0);
                assertNull(rows.getObject("total_tokens"));
                assertTrue(rows.next());
                assertEquals("DATA_LOSS", rows.getString("grpc_code"));
                assertEquals(8, rows.getInt("total_tokens"));
                assertNull(rows.getObject("estimated_reference_usd"));
                assertTrue(rows.next());
                assertEquals("FAILED", rows.getString("outcome"));
                assertEquals("RESOURCE_EXHAUSTED", rows.getString("grpc_code"));
                assertEquals(0, rows.getInt("retries"));
                assertTrue(rows.next());
                assertEquals("INVALID_ARGUMENT", rows.getString("grpc_code"));
                assertEquals(0, rows.getInt("attempt_count"));
                assertTrue(rows.next());
                assertEquals(1, rows.getInt("retries"));
                assertEquals(5, rows.getInt("total_tokens"));
                assertEquals(1, rows.getInt("attempts_with_totals"));
                assertNull(rows.getObject("estimated_reference_usd"));
                assertTrue(rows.getLong("latency_ms") >= 950);
                try (var attempts = db.prepareStatement("""
                        SELECT http_status FROM contracts.gemini_attempts WHERE extraction_id = ? ORDER BY attempt_no
                        """)) {
                    attempts.setObject(1, rows.getObject("extraction_id"));
                    try (var statuses = attempts.executeQuery()) {
                        assertTrue(statuses.next());
                        assertEquals(503, statuses.getInt(1));
                        assertTrue(statuses.next());
                        assertEquals(200, statuses.getInt(1));
                        assertFalse(statuses.next());
                    }
                }
                assertFalse(rows.next());
            }
        }
    }

    private void failure(Status.Code expected) {
        var error = assertThrows(StatusRuntimeException.class, () -> client.extractTerms(request));
        assertEquals(expected, error.getStatus().getCode());
        assertFalse(error.getMessage().contains("sensitive provider message"));
    }
}
