package io.github.rahulmirashi.contracts;

import io.github.rahulmirashi.contracts.v1.ContractServiceGrpc;
import io.github.rahulmirashi.contracts.v1.ContractTerms;
import io.github.rahulmirashi.contracts.v1.FieldViolation;
import io.github.rahulmirashi.contracts.v1.PaymentFrequency;
import io.github.rahulmirashi.contracts.v1.PaymentRequest;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.ManagedChannelBuilder;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.*;

class ContractServiceTest {
    private static final ContractTerms TERMS = ContractTerms.newBuilder()
            .setPartnerName("Test Studio").setRevenueShareBps(6500).setCurrency("INR")
            .setStartDate("2028-02-29").setEndDate("2028-02-29")
            .setPaymentFrequency(PaymentFrequency.PAYMENT_FREQUENCY_QUARTERLY).build();

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 6500, 10000})
    void acceptsInclusiveShareBoundsAndSameDayContracts(int share) {
        var result = TermsValidator.validate(TERMS.toBuilder().setRevenueShareBps(share).build());
        assertTrue(result.getValid());
        assertEquals(0, result.getViolationsCount());
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 10001})
    void rejectsInvalidShares(int share) {
        assertInvalid(TERMS.toBuilder().setRevenueShareBps(share).build(), "revenue_share_bps");
    }

    @Test
    void reportsAllMissingFields() {
        assertInvalid(ContractTerms.getDefaultInstance(), "partner_name", "revenue_share_bps",
                "currency", "start_date", "end_date", "payment_frequency");
    }

    @Test
    void rejectsUnknownFrequencyAndWhitespace() {
        assertInvalid(TERMS.toBuilder().setPartnerName("  ").setPaymentFrequencyValue(99).build(),
                "partner_name", "payment_frequency");
    }

    @ParameterizedTest
    @ValueSource(strings = {"usd", "XYZ", "XXX"})
    void rejectsInvalidCurrency(String currency) {
        assertInvalid(TERMS.toBuilder().setCurrency(currency).build(), "currency");
    }

    @ParameterizedTest
    @ValueSource(strings = {"2027-02-29", "2026-13-01", "01/01/2026", "0000-01-01"})
    void rejectsMalformedDates(String date) {
        assertInvalid(TERMS.toBuilder().setStartDate(date).build(), "start_date");
    }

    @Test
    void roundTripOverLoopback() throws Exception {
        var server = ContractServer.start(0);
        try {
            var channel = ManagedChannelBuilder.forAddress("127.0.0.1", server.getPort()).usePlaintext().build();
            try {
                var client = ContractServiceGrpc.newBlockingStub(channel);
                var monthly = TERMS.toBuilder()
                        .setPaymentFrequency(PaymentFrequency.PAYMENT_FREQUENCY_MONTHLY).build();
                assertTrue(client.withDeadlineAfter(5, TimeUnit.SECONDS).validateTerms(monthly).getValid());
                var invalid = monthly.toBuilder().clearRevenueShareBps().setEndDate("2028-02-28").build();
                var result = client.withDeadlineAfter(5, TimeUnit.SECONDS).validateTerms(invalid);
                assertFalse(result.getValid());
                assertEquals(List.of("revenue_share_bps", "end_date"),
                        result.getViolationsList().stream().map(FieldViolation::getField).toList());

                var payment = PaymentRequest.newBuilder().setTerms(monthly).setEligibleRevenue("10.00").build();
                var estimate = client.withDeadlineAfter(5, TimeUnit.SECONDS).calculatePayment(payment);
                assertEquals("6.50", estimate.getPartnerAmount());
                assertEquals("3.50", estimate.getPlatformAmount());
                var error = assertThrows(StatusRuntimeException.class, () ->
                        client.withDeadlineAfter(5, TimeUnit.SECONDS)
                                .calculatePayment(payment.toBuilder().setTerms(invalid).build()));
                assertEquals(Status.Code.INVALID_ARGUMENT, error.getStatus().getCode());
                assertTrue(error.getStatus().getDescription().contains("revenue_share_bps"));
            } finally {
                channel.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
            }
        } finally {
            server.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    private static void assertInvalid(ContractTerms input, String... fields) {
        var result = TermsValidator.validate(input);
        assertFalse(result.getValid());
        assertEquals(List.of(fields), result.getViolationsList().stream().map(FieldViolation::getField).toList());
    }
}
