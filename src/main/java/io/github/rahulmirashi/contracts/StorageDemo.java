package io.github.rahulmirashi.contracts;

import io.github.rahulmirashi.contracts.v1.*;
import io.grpc.ManagedChannelBuilder;
import java.util.concurrent.TimeUnit;

/** Run once to create an example, then pass the printed ID to read it again. */
public final class StorageDemo {
    public static void main(String[] args) throws InterruptedException {
        var channel = ManagedChannelBuilder.forAddress("127.0.0.1", ContractServer.PORT).usePlaintext().build();
        try {
            var client = ContractServiceGrpc.newBlockingStub(channel).withDeadlineAfter(10, TimeUnit.SECONDS);
            if (args.length > 0) {
                System.out.println(client.getContract(ContractKey.newBuilder().setContractId(args[0]).build()));
                return;
            }
            var terms = ContractTerms.newBuilder().setPartnerName("Example Music")
                    .setRevenueShareBps(6500).setCurrency("USD")
                    .setStartDate("2026-01-01").setEndDate("2026-12-31")
                    .setPaymentFrequency(PaymentFrequency.PAYMENT_FREQUENCY_MONTHLY).build();
            var first = client.createContract(terms);
            var revised = client.reviseContract(RevisionRequest.newBuilder().setBase(first.getKey())
                    .setTerms(terms.toBuilder().setRevenueShareBps(7000)).build());
            var reviewed = client.reviewContract(ReviewRequest.newBuilder().setKey(revised.getKey())
                    .setReviewer("Demo reviewer").setDecision(ReviewDecision.APPROVED).build());
            System.out.println(reviewed);
        } finally {
            channel.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
        }
    }
}
