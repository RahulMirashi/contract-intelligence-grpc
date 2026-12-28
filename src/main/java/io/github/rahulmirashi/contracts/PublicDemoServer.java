package io.github.rahulmirashi.contracts;

import com.google.protobuf.Message;
import com.google.protobuf.util.JsonFormat;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.rahulmirashi.contracts.v1.ContractServiceGrpc;
import io.github.rahulmirashi.contracts.v1.ContractTerms;
import io.github.rahulmirashi.contracts.v1.PaymentRequest;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

final class PublicDemoServer {
    static final int MAX_REQUEST_BYTES = 4096;
    private static final String MODE_MARKER = "<meta name=\"contractiq-mode\" content=\"local\"";
    private static final String VALIDATE = "/api/validate";
    private static final String PAYMENT = "/api/payment";
    private static final String STARTUP_PAYMENT = """
            {"terms":{"partnerName":"Example Music","revenueShareBps":6500,"currency":"USD",
             "startDate":"2026-01-01","endDate":"2026-12-31","paymentFrequency":"PAYMENT_FREQUENCY_MONTHLY"},
             "eligibleRevenue":"0.00"}
            """;
    private final ContractServiceGrpc.ContractServiceBlockingStub client;
    private final URI origin;
    private final byte[] index;
    private final RequestBudget budget;

    PublicDemoServer(ContractServiceGrpc.ContractServiceBlockingStub client, URI origin, byte[] index,
                     RequestBudget budget) {
        this.client = client;
        this.origin = origin;
        this.index = index;
        this.budget = budget;
    }

    static void run(boolean container, int defaultPort) throws IOException, InterruptedException {
        var env = System.getenv();
        URI origin = parseOrigin(env.getOrDefault("CONTRACTIQ_PUBLIC_ORIGIN", ""));
        int port = Integer.parseInt(env.getOrDefault("PORT", Integer.toString(defaultPort)));
        if (port < 1 || port > 65535) throw new IllegalArgumentException("PORT must be between 1 and 65535.");
        String html = Files.readString(DashboardServer.DIST.resolve("index.html"));
        if (!html.contains(MODE_MARKER)) throw new IllegalStateException("Rebuild the dashboard for public demo mode.");
        byte[] index = html.replace(MODE_MARKER, "<meta name=\"contractiq-mode\" content=\"public-demo\"")
                .getBytes(StandardCharsets.UTF_8);

        // JDK HTTP server properties are read on its first creation. Request and response times use seconds.
        System.setProperty("jdk.httpserver.maxConnections", "64");
        System.setProperty("sun.net.httpserver.maxReqHeaderSize", "8192");
        System.setProperty("sun.net.httpserver.maxReqTime", "5");
        System.setProperty("sun.net.httpserver.maxRspTime", "10");
        System.setProperty("sun.net.httpserver.idleInterval", "10");
        System.setProperty("sun.net.httpserver.drainAmount", "0");

        var grpc = ContractServer.startPublicDemo(MAX_REQUEST_BYTES);
        var channel = ManagedChannelBuilder.forAddress("127.0.0.1", grpc.getPort()).usePlaintext().build();
        var workers = new ThreadPoolExecutor(6, 6, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(24));
        try {
            var app = new PublicDemoServer(ContractServiceGrpc.newBlockingStub(channel), origin, index,
                    new RequestBudget());
            // Initialize JSON handling, loopback gRPC, validation and decimal arithmetic before serving traffic.
            app.call(PAYMENT, STARTUP_PAYMENT.getBytes(StandardCharsets.UTF_8), 35);
            var web = HttpServer.create(new InetSocketAddress(container ? "0.0.0.0" : "127.0.0.1", port), 32);
            web.createContext("/", app::handle);
            web.setExecutor(workers);
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                web.stop(0);
                grpc.shutdownNow();
            }));
            web.start();
            System.out.println("ContractIQ public demo listening on HTTP port " + port + " for " + origin);
            grpc.awaitTermination();
        } finally {
            workers.shutdownNow();
            channel.shutdownNow();
            grpc.shutdownNow();
        }
    }

    static URI parseOrigin(String value) {
        var error = new IllegalArgumentException("Set CONTRACTIQ_PUBLIC_ORIGIN to a canonical HTTPS origin, "
                + "or http://127.0.0.1:<port> for local preview.");
        try {
            URI origin = new URI(value);
            String host = origin.getHost();
            int port = origin.getPort();
            boolean https = "https".equals(origin.getScheme()) && port != 443;
            boolean preview = "http".equals(origin.getScheme()) && "127.0.0.1".equals(host) && port > 0 && port != 80;
            if (host == null || port == 0 || port > 65535 || !(https || preview)) throw error;
            String authority = host.toLowerCase(Locale.ROOT) + (port == -1 ? "" : ":" + port);
            if (!value.equals(origin.getScheme() + "://" + authority)) throw error;
            return origin;
        } catch (URISyntaxException ignored) {
            throw error;
        }
    }

    void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            DashboardServer.setPageHeaders(exchange);
            var headers = exchange.getRequestHeaders();
            var response = exchange.getResponseHeaders();
            response.set("Referrer-Policy", "no-referrer");
            if (!List.of(origin.getRawAuthority()).equals(headers.get("Host"))
                    || (headers.containsKey("Origin") && !List.of(origin.toString()).equals(headers.get("Origin")))) {
                reject(exchange, 403, "Request origin is not allowed.");
                return;
            }
            if ("https".equals(origin.getScheme())) response.set("Strict-Transport-Security", "max-age=31536000");

            String path = exchange.getRequestURI().getRawPath();
            String method = exchange.getRequestMethod();
            if (VALIDATE.equals(path) || PAYMENT.equals(path)) {
                if (!"POST".equals(method)) {
                    response.set("Allow", "POST");
                    reject(exchange, 405, "Use POST for this operation.");
                } else {
                    handleApi(exchange, path);
                }
            } else if ("GET".equals(method) && ("/".equals(path) || "/index.html".equals(path))) {
                DashboardServer.send(exchange, 200, "text/html; charset=utf-8", index);
            } else if ("GET".equals(method)) {
                DashboardServer.serveStatic(exchange, path);
            } else {
                reject(exchange, 404, "This operation is unavailable in the public demo.");
            }
        }
    }

    private void handleApi(HttpExchange exchange, String path) throws IOException {
        var headers = exchange.getRequestHeaders();
        if (!List.of("1").equals(headers.get("X-Dashboard"))) {
            reject(exchange, 403, "Dashboard requests require X-Dashboard.");
            return;
        }
        if (!List.of("application/json").equals(headers.get("Content-Type")) || headers.containsKey("Content-Encoding")) {
            reject(exchange, 415, "Send an uncompressed application/json request.");
            return;
        }
        if (!budget.tryTake(System.nanoTime())) {
            exchange.getResponseHeaders().set("Retry-After", "1");
            reject(exchange, 429, "The demo is busy. Try again shortly.");
            return;
        }
        String length = headers.getFirst("Content-Length");
        if (length != null && Long.parseLong(length) > MAX_REQUEST_BYTES) {
            reject(exchange, 413, "Demo requests are limited to 4 KiB.");
            return;
        }
        byte[] bytes = exchange.getRequestBody().readNBytes(MAX_REQUEST_BYTES + 1);
        if (bytes.length > MAX_REQUEST_BYTES) {
            reject(exchange, 413, "Demo requests are limited to 4 KiB.");
            return;
        }

        String json;
        try {
            json = call(path, bytes, 2);
        } catch (StatusRuntimeException e) {
            if (e.getStatus().getCode() == Status.Code.INVALID_ARGUMENT) {
                reject(exchange, 400, e.getStatus().getDescription());
            } else {
                reject(exchange, 503, "The demo service is temporarily unavailable.");
            }
            return;
        } catch (IOException | IllegalArgumentException e) {
            reject(exchange, 400, "Invalid demo request.");
            return;
        }
        DashboardServer.send(exchange, 200, "application/json", json.getBytes(StandardCharsets.UTF_8));
    }

    private String call(String path, byte[] bytes, int deadlineSeconds) throws IOException {
        Message result;
        if (VALIDATE.equals(path)) {
            var terms = DashboardServer.parse(bytes, ContractTerms.newBuilder()).build();
            result = client.withDeadlineAfter(deadlineSeconds, TimeUnit.SECONDS).validateTerms(terms);
        } else {
            var payment = DashboardServer.parse(bytes, PaymentRequest.newBuilder()).build();
            result = client.withDeadlineAfter(deadlineSeconds, TimeUnit.SECONDS).calculatePayment(payment);
        }
        return JsonFormat.printer().includingDefaultValueFields().print(result);
    }

    private static void reject(HttpExchange exchange, int status, String message) throws IOException {
        exchange.getResponseHeaders().set("Connection", "close");
        DashboardServer.send(exchange, status, "text/plain; charset=utf-8", message.getBytes(StandardCharsets.UTF_8));
    }

    static final class RequestBudget {
        private static final long REQUEST_INTERVAL = TimeUnit.MILLISECONDS.toNanos(200);
        private static final long CAPACITY = 60 * REQUEST_INTERVAL;
        private long updatedAt = System.nanoTime();
        private long debt;

        synchronized boolean tryTake(long now) {
            // Concurrent callers can sample the clock before acquiring this monitor.
            long elapsed = now - updatedAt;
            if (elapsed > 0) {
                debt = Math.max(0, debt - elapsed);
                updatedAt = now;
            }
            if (debt > CAPACITY - REQUEST_INTERVAL) return false;
            debt += REQUEST_INTERVAL;
            return true;
        }
    }
}
