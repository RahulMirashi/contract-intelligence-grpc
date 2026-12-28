package io.github.rahulmirashi.contracts;

import com.google.gson.JsonParser;
import io.github.rahulmirashi.contracts.v1.ContractServiceGrpc;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class DashboardServerTest {
    @Test void forwardsPdfAndMoneyToGrpcWithoutCredentials() throws Exception {
        var server = ContractServer.start(0);
        var channel = ManagedChannelBuilder.forAddress("127.0.0.1", server.getPort()).usePlaintext().build();
        try {
            var gateway = new DashboardServer(ContractServiceGrpc.newBlockingStub(channel), null, null);
            var workspace = JsonParser.parseString(gateway.api("/api/workspace", new byte[0])).getAsJsonObject();
            assertFalse(workspace.get("storage").getAsBoolean());
            assertTrue(workspace.get("model").isJsonNull());
            var pdf = PdfIngestorTest.pdf(false, "Demo partner").toByteArray();
            assertTrue(gateway.api("/api/ingest", pdf).contains("Demo partner"));
            assertEquals(Status.Code.FAILED_PRECONDITION, assertThrows(StatusRuntimeException.class,
                    () -> gateway.api("/api/extract", pdf)).getStatus().getCode());
            byte[] request = """
                    {"terms":{"partnerName":"Demo","revenueShareBps":0,"currency":"USD",
                    "startDate":"2026-01-01","endDate":"2026-12-31","paymentFrequency":"PAYMENT_FREQUENCY_MONTHLY"},
                    "eligibleRevenue":"9007199254740993.01"}
                    """.getBytes(StandardCharsets.UTF_8);
            var payment = JsonParser.parseString(gateway.api("/api/payment", request)).getAsJsonObject();
            assertEquals("9007199254740993.01", payment.get("platformAmount").getAsString());
            assertEquals("0.00", payment.get("partnerAmount").getAsString());
        } finally {
            channel.shutdownNow();
            server.shutdownNow();
        }
    }
}
