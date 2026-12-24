package io.github.rahulmirashi.contracts;

import io.github.rahulmirashi.contracts.v1.*;
import io.grpc.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "CONTRACT_DB_TEST", matches = "true")
class ContractStorageTest {
    private static final ContractTerms TERMS = ContractTerms.newBuilder()
            .setPartnerName("O'Brien Test").setRevenueShareBps(0).setCurrency("INR")
            .setStartDate("2026-01-01").setEndDate("2026-12-31")
            .setPaymentFrequency(PaymentFrequency.PAYMENT_FREQUENCY_QUARTERLY).build();

    private Server server;
    private ManagedChannel channel;
    private ContractServiceGrpc.ContractServiceBlockingStub client;

    @BeforeEach
    void start() throws Exception {
        var store = ContractStore.fromEnvironment();
        assertNotNull(store, "Set CONTRACT_DB_URL for integration tests");
        server = ContractServer.start(0, store);
        channel = ManagedChannelBuilder.forAddress("127.0.0.1", server.getPort()).usePlaintext().build();
        client = ContractServiceGrpc.newBlockingStub(channel).withDeadlineAfter(15, TimeUnit.SECONDS);
    }

    @AfterEach
    void stop() throws Exception {
        if (channel != null) channel.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
        if (server != null) server.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
    }

    @Test
    void keepsDecisionsWithTheirVersionAfterRestart() throws Exception {
        var first = client.createContract(TERMS);
        assertEquals(1, first.getKey().getVersion());
        assertEquals(TERMS, first.getTerms());
        var review = ReviewRequest.newBuilder().setReviewer("Reviewer")
                .setKey(first.getKey()).setDecision(ReviewDecision.REJECTED).build();
        var rejected = client.reviewContract(review);
        assertEquals(ReviewDecision.REJECTED, rejected.getDecision());
        assertFalse(rejected.getReviewedAt().isBlank());
        var next = client.reviseContract(RevisionRequest.newBuilder().setBase(first.getKey())
                .setTerms(TERMS.toBuilder().setRevenueShareBps(6500)).build());
        assertEquals(2, next.getKey().getVersion());
        assertEquals(ReviewDecision.PENDING, next.getDecision());
        var approved = client.reviewContract(review.toBuilder().setKey(next.getKey())
                .setDecision(ReviewDecision.APPROVED).build());
        assertEquals(ReviewDecision.APPROVED, approved.getDecision());
        stop();
        start();
        assertEquals(rejected, client.getContract(first.getKey()));
        assertEquals(approved, client.getContract(first.getKey().toBuilder().clearVersion().build()));
        expect(Status.Code.ALREADY_EXISTS, () -> client.reviewContract(review));
    }

    @Test
    void refusesInvalidWritesAndMissingVersions() {
        expect(Status.Code.INVALID_ARGUMENT, () -> client.createContract(ContractTerms.getDefaultInstance()));
        expect(Status.Code.INVALID_ARGUMENT, () -> client.getContract(ContractKey.getDefaultInstance()));
        var missing = ContractKey.newBuilder().setContractId(UUID.randomUUID().toString()).setVersion(1).build();
        expect(Status.Code.NOT_FOUND, () -> client.getContract(missing));
        expect(Status.Code.NOT_FOUND, () -> client.reviseContract(
                RevisionRequest.newBuilder().setBase(missing).setTerms(TERMS).build()));
        var first = client.createContract(TERMS);
        expect(Status.Code.INVALID_ARGUMENT, () -> client.reviewContract(
                ReviewRequest.newBuilder().setKey(first.getKey()).setReviewer("Demo").build()));
        expect(Status.Code.INVALID_ARGUMENT, () -> client.reviseContract(
                RevisionRequest.newBuilder().setBase(first.getKey()).setTerms(TERMS.toBuilder().clearRevenueShareBps()).build()));
        assertEquals(first, client.getContract(first.getKey()));
    }

    @Test
    void onlyOneWriterCanAdvanceTheSameVersion() throws Exception {
        var key = client.createContract(TERMS).getKey();
        var pool = Executors.newFixedThreadPool(2);
        try {
            var barrier = new CyclicBarrier(2);
            Callable<Status.Code> edit = () -> {
                barrier.await(5, TimeUnit.SECONDS);
                try {
                    client.reviseContract(RevisionRequest.newBuilder().setBase(key).setTerms(TERMS).build());
                    return Status.Code.OK;
                } catch (StatusRuntimeException ex) {
                    return ex.getStatus().getCode();
                }
            };
            var results = pool.invokeAll(List.of(edit, edit));
            var codes = List.of(results.get(0).get(), results.get(1).get());
            assertTrue(codes.contains(Status.Code.OK) && codes.contains(Status.Code.ABORTED), codes.toString());
        } finally {
            pool.shutdownNow();
        }
    }

    private void expect(Status.Code expected, Runnable action) {
        assertEquals(expected, assertThrows(StatusRuntimeException.class, action::run).getStatus().getCode());
    }
}
