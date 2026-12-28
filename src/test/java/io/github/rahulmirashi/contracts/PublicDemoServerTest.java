package io.github.rahulmirashi.contracts;

import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import io.github.rahulmirashi.contracts.v1.ContractServiceGrpc;
import io.github.rahulmirashi.contracts.v1.PdfRequest;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class PublicDemoServerTest {
    private static final String TERMS = """
            {"partnerName":"Synthetic partner","revenueShareBps":6525,"currency":"USD",
             "startDate":"2026-01-01","endDate":"2026-12-31","paymentFrequency":"PAYMENT_FREQUENCY_MONTHLY"}
            """;

    @Test void exposesOnlyStatelessOperationsOverHttpAndGrpc() throws Exception {
        var grpc = ContractServer.startPublicDemo(PublicDemoServer.MAX_REQUEST_BYTES);
        var channel = ManagedChannelBuilder.forAddress("127.0.0.1", grpc.getPort()).usePlaintext().build();
        var web = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var origin = PublicDemoServer.parseOrigin("http://127.0.0.1:" + web.getAddress().getPort());
        var rpc = ContractServiceGrpc.newBlockingStub(channel);
        var app = new PublicDemoServer(rpc, origin, "Synthetic demo".getBytes(StandardCharsets.UTF_8),
                new PublicDemoServer.RequestBudget());
        web.createContext("/", app::handle);
        web.start();
        var client = HttpClient.newHttpClient();
        try {
            var home = send(client, HttpRequest.newBuilder(origin.resolve("/index.html?demo=off")));
            assertEquals(200, home.statusCode());
            assertEquals("Synthetic demo", home.body());
            assertEquals("no-store", home.headers().firstValue("Cache-Control").orElseThrow());
            assertTrue(home.headers().firstValue("Content-Security-Policy").orElseThrow().contains("frame-ancestors 'none'"));

            for (String path : new String[]{"workspace", "ingest", "extract", "create", "get", "revise", "review",
                    "val%69date", "payment/", "future"}) {
                assertEquals(404, send(client, api(origin, path, HttpRequest.BodyPublishers.ofString("{}"))).statusCode(), path);
            }
            assertEquals(403, send(client, api(origin, "validate", HttpRequest.BodyPublishers.ofString(TERMS))
                    .header("Origin", "https://example.test")
                    .header("X-Forwarded-Host", origin.getRawAuthority())).statusCode());
            assertEquals(403, send(client, HttpRequest.newBuilder(origin.resolve("/api/validate"))
                    .POST(HttpRequest.BodyPublishers.ofString(TERMS))).statusCode());
            assertEquals(405, send(client, HttpRequest.newBuilder(origin.resolve("/api/payment"))).statusCode());
            assertEquals(415, send(client, api(origin, "validate", HttpRequest.BodyPublishers.ofString(TERMS))
                    .setHeader("Content-Type", "application/pdf")).statusCode());
            assertEquals(415, send(client, api(origin, "validate", HttpRequest.BodyPublishers.ofString(TERMS))
                    .header("Content-Encoding", "gzip")).statusCode());

            byte[] oversized = new byte[PublicDemoServer.MAX_REQUEST_BYTES + 1];
            assertEquals(413, send(client, api(origin, "validate", HttpRequest.BodyPublishers.ofByteArray(oversized))).statusCode());
            var chunked = HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(oversized));
            assertEquals(413, send(client, api(origin, "payment", chunked)).statusCode());
            assertEquals(400, send(client, api(origin, "payment", HttpRequest.BodyPublishers.ofString("{"))).statusCode());

            var validation = send(client, api(origin, "validate", HttpRequest.BodyPublishers.ofString(TERMS))
                    .header("Origin", origin.toString()));
            assertEquals(200, validation.statusCode());
            assertTrue(JsonParser.parseString(validation.body()).getAsJsonObject().get("valid").getAsBoolean());
            var payment = send(client, api(origin, "payment", HttpRequest.BodyPublishers.ofString(
                    "{\"terms\":" + TERMS + ",\"eligibleRevenue\":\"100000.00\"}")));
            assertEquals(200, payment.statusCode());
            assertEquals("65250.00", JsonParser.parseString(payment.body()).getAsJsonObject().get("partnerAmount").getAsString());
            assertEquals(Status.Code.UNIMPLEMENTED, assertThrows(StatusRuntimeException.class,
                    () -> rpc.withDeadlineAfter(2, TimeUnit.SECONDS).ingestPdf(PdfRequest.getDefaultInstance())).getStatus().getCode());
            assertEquals(2, grpc.getServices().get(0).getMethods().size());
        } finally {
            web.stop(0);
            channel.shutdownNow();
            grpc.shutdownNow();
        }
    }

    @Test void acceptsOnlyCanonicalOrigins() {
        assertEquals("https://demo.example.test", PublicDemoServer.parseOrigin("https://demo.example.test").toString());
        assertEquals("http://127.0.0.1:5181", PublicDemoServer.parseOrigin("http://127.0.0.1:5181").toString());
        for (String origin : new String[]{"", "*", "http://example.test", "https://demo.example.test/",
                "https://demo.example.test:443", "https://demo.example.test/path", "https://demo.example.test?demo",
                "https://user@demo.example.test"}) {
            assertThrows(IllegalArgumentException.class, () -> PublicDemoServer.parseOrigin(origin), origin);
        }
    }

    @Test void limitsBurstsAndRefillsWithoutTrackingVisitors() {
        var budget = new PublicDemoServer.RequestBudget();
        long start = System.nanoTime();
        for (int i = 0; i < 60; i++) assertTrue(budget.tryTake(start));
        assertFalse(budget.tryTake(start));
        long next = start + TimeUnit.MILLISECONDS.toNanos(200);
        assertTrue(budget.tryTake(next));
        assertFalse(budget.tryTake(start));
        assertFalse(budget.tryTake(next));
    }

    private static HttpRequest.Builder api(URI origin, String route, HttpRequest.BodyPublisher body) {
        return HttpRequest.newBuilder(origin.resolve("/api/" + route)).header("X-Dashboard", "1")
                .header("Content-Type", "application/json").POST(body);
    }

    private static HttpResponse<String> send(HttpClient client, HttpRequest.Builder request) throws Exception {
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
