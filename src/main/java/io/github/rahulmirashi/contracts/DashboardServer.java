package io.github.rahulmirashi.contracts;

import com.google.gson.JsonObject;
import com.google.protobuf.ByteString;
import com.google.protobuf.Message;
import com.google.protobuf.util.JsonFormat;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.rahulmirashi.contracts.v1.*;
import io.grpc.ManagedChannelBuilder;
import io.grpc.StatusRuntimeException;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

// Same-origin adapter for a single trusted local workstation.
public final class DashboardServer {
    static final Path DIST = Path.of("dashboard", "dist");
    // Compose publishes HTTP to loopback only. gRPC always stays inside the process host.
    private static final boolean CONTAINER = Boolean.getBoolean("dashboard.container");
    private static final int WEB_PORT = CONTAINER ? 5180 : 5173;
    private static final String HOST = "127.0.0.1:" + WEB_PORT;
    private final ContractServiceGrpc.ContractServiceBlockingStub client;
    private final ContractStore store;
    private final String model;

    DashboardServer(ContractServiceGrpc.ContractServiceBlockingStub client, ContractStore store, String model) {
        this.client = client;
        this.store = store;
        this.model = model;
    }

    public static void main(String[] args) throws Exception {
        if (!Files.isRegularFile(DIST.resolve("index.html"))) {
            throw new IllegalStateException("Build the UI with npm --prefix dashboard run build first.");
        }
        switch (System.getenv().getOrDefault("CONTRACTIQ_MODE", "local")) {
            case "public-demo" -> PublicDemoServer.run(CONTAINER, WEB_PORT);
            case "local" -> runLocal();
            default -> throw new IllegalArgumentException("CONTRACTIQ_MODE must be local or public-demo.");
        }
    }

    private static void runLocal() throws Exception {
        var store = ContractStore.fromEnvironment();
        var gemini = GeminiClient.fromEnvironment();
        var web = HttpServer.create(new InetSocketAddress(CONTAINER ? "0.0.0.0" : "127.0.0.1", WEB_PORT), 0);
        var grpc = ContractServer.start(ContractServer.PORT, store, gemini);
        var channel = ManagedChannelBuilder.forAddress("127.0.0.1", grpc.getPort()).usePlaintext()
                .maxInboundMessageSize(16 * 1024 * 1024).build();
        var app = new DashboardServer(ContractServiceGrpc.newBlockingStub(channel), store,
                gemini == null ? null : gemini.model);
        var workers = Executors.newFixedThreadPool(6);
        web.createContext("/", app::handle);
        web.setExecutor(workers);
        web.start();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            web.stop(0);
            workers.shutdownNow();
            channel.shutdownNow();
            grpc.shutdownNow();
        }));
        System.out.println("Dashboard at http://" + HOST + " and gRPC on " + grpc.getPort());
        grpc.awaitTermination();
    }

    void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            var headers = exchange.getRequestHeaders();
            String origin = headers.getFirst("Origin");
            if (!HOST.equals(headers.getFirst("Host")) || (origin != null && !origin.equals("http://" + HOST))) {
                exchange.sendResponseHeaders(403, -1);
                return;
            }
            setPageHeaders(exchange);
            String path = exchange.getRequestURI().getPath();
            if ("GET".equals(exchange.getRequestMethod())) {
                serveStatic(exchange, path);
                return;
            }
            if (!"POST".equals(exchange.getRequestMethod()) || !"1".equals(headers.getFirst("X-Dashboard"))) {
                exchange.sendResponseHeaders(403, -1);
                return;
            }
            String body;
            int status = 200;
            try {
                int limit = path.equals("/api/ingest") || path.equals("/api/extract") ? PdfIngestor.MAX_BYTES : 65536;
                byte[] bytes = exchange.getRequestBody().readNBytes(limit + 1);
                if (bytes.length > limit) throw new IllegalArgumentException();
                body = api(path, bytes);
            } catch (StatusRuntimeException e) {
                status = 400;
                body = e.getStatus().getDescription();
                if (body == null) body = "The service could not complete this request.";
            } catch (SQLException e) {
                status = 503;
                body = "PostgreSQL is unavailable. Check the local database.";
            } catch (IOException | IllegalArgumentException e) {
                status = 400;
                body = "Invalid request or file too large.";
            }
            send(exchange, status, status == 200 ? "application/json" : "text/plain; charset=utf-8",
                    body.getBytes(StandardCharsets.UTF_8));
        }
    }

    static void setPageHeaders(HttpExchange exchange) {
        var headers = exchange.getResponseHeaders();
        headers.set("Cache-Control", "no-store");
        headers.set("X-Content-Type-Options", "nosniff");
        headers.set("Content-Security-Policy", "default-src 'self'; style-src 'self' 'unsafe-inline'; frame-ancestors 'none'; object-src 'none'; base-uri 'none'; form-action 'none'");
    }

    static void serveStatic(HttpExchange exchange, String path) throws IOException {
        if (path == null || !path.startsWith("/")) {
            exchange.sendResponseHeaders(404, -1);
            return;
        }
        String file = path.equals("/") ? "index.html" : path.substring(1);
        if (!(file.equals("index.html") || file.matches("assets/[a-zA-Z0-9._-]+[.](css|js|woff2)"))
                || !Files.isRegularFile(DIST.resolve(file))) {
            exchange.sendResponseHeaders(404, -1);
            return;
        }
        Path asset = DIST.resolve(file);
        exchange.getResponseHeaders().set("Content-Type", switch (file.substring(file.lastIndexOf('.') + 1)) {
            case "css" -> "text/css";
            case "js" -> "text/javascript";
            case "woff2" -> "font/woff2";
            default -> "text/html; charset=utf-8";
        });
        exchange.sendResponseHeaders(200, Files.size(asset));
        Files.copy(asset, exchange.getResponseBody());
    }

    static void send(HttpExchange exchange, int status, String type, byte[] data) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", type);
        exchange.sendResponseHeaders(status, data.length);
        exchange.getResponseBody().write(data);
    }

    String api(String path, byte[] bytes) throws IOException, SQLException {
        if (path.equals("/api/workspace")) {
            var state = store == null ? new JsonObject() : store.dashboard();
            state.addProperty("storage", store != null);
            state.addProperty("model", model);
            return state.toString();
        }
        var rpc = client.withDeadlineAfter(path.equals("/api/extract") ? 135 : 30, TimeUnit.SECONDS);
        Message result = switch (path) {
            case "/api/ingest" -> rpc.ingestPdf(pdf(bytes));
            case "/api/extract" -> rpc.extractTerms(pdf(bytes));
            case "/api/create" -> rpc.createContract(parse(bytes, ContractTerms.newBuilder()).build());
            case "/api/get" -> rpc.getContract(parse(bytes, ContractKey.newBuilder()).build());
            case "/api/revise" -> rpc.reviseContract(parse(bytes, RevisionRequest.newBuilder()).build());
            case "/api/review" -> rpc.reviewContract(parse(bytes, ReviewRequest.newBuilder()).build());
            case "/api/payment" -> rpc.calculatePayment(parse(bytes, PaymentRequest.newBuilder()).build());
            case "/api/validate" -> rpc.validateTerms(parse(bytes, ContractTerms.newBuilder()).build());
            default -> throw new IllegalArgumentException();
        };
        return JsonFormat.printer().includingDefaultValueFields().print(result);
    }

    private static PdfRequest pdf(byte[] bytes) {
        return PdfRequest.newBuilder().setPdf(ByteString.copyFrom(bytes)).build();
    }

    static <T extends Message.Builder> T parse(byte[] bytes, T builder) throws IOException {
        JsonFormat.parser().merge(new String(bytes, StandardCharsets.UTF_8), builder);
        return builder;
    }
}
