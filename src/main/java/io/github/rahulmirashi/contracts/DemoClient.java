package io.github.rahulmirashi.contracts;

import io.github.rahulmirashi.contracts.v1.ContractServiceGrpc;
import io.github.rahulmirashi.contracts.v1.ContractTerms;
import io.github.rahulmirashi.contracts.v1.PaymentFrequency;
import io.github.rahulmirashi.contracts.v1.PaymentRequest;
import io.grpc.ManagedChannelBuilder;
import java.util.concurrent.TimeUnit;

public final class DemoClient {
    public static void main(String[] args) throws InterruptedException {
        var channel = ManagedChannelBuilder.forAddress("127.0.0.1", ContractServer.PORT)
                .usePlaintext().build();
        try {
            var client = ContractServiceGrpc.newBlockingStub(channel);
            var terms = ContractTerms.newBuilder()
                    .setPartnerName("Example Music")
                    .setRevenueShareBps(6500)
                    .setCurrency("USD")
                    .setStartDate("2026-01-01")
                    .setEndDate("2026-12-31")
                    .setPaymentFrequency(PaymentFrequency.PAYMENT_FREQUENCY_MONTHLY)
                    .build();
            var invalid = terms.toBuilder().setRevenueShareBps(10500).setEndDate("2025-12-31").build();
            for (var input : new ContractTerms[]{terms, invalid}) {
                var response = client.withDeadlineAfter(5, TimeUnit.SECONDS).validateTerms(input);
                System.out.printf("Share %d bps: valid=%s%n", input.getRevenueShareBps(), response.getValid());
                response.getViolationsList().forEach(v ->
                        System.out.println("  " + v.getField() + ": " + v.getMessage()));
            }
            var request = PaymentRequest.newBuilder()
                    .setTerms(terms).setEligibleRevenue("100000.00").build();
            var estimate = client.withDeadlineAfter(5, TimeUnit.SECONDS).calculatePayment(request);
            System.out.printf("%s %s: partner %s, platform %s%n", estimate.getCurrency(),
                    estimate.getEligibleRevenue(), estimate.getPartnerAmount(), estimate.getPlatformAmount());
        } finally {
            channel.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
        }
    }
}
