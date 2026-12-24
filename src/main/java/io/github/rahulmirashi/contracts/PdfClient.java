package io.github.rahulmirashi.contracts;

import com.google.protobuf.ByteString;
import io.github.rahulmirashi.contracts.v1.ContractServiceGrpc;
import io.github.rahulmirashi.contracts.v1.PdfRequest;
import io.grpc.ManagedChannelBuilder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

public final class PdfClient {
    public static void main(String[] args) throws Exception {
        boolean extract = args.length == 2 && args[1].equals("--gemini");
        if (args.length != 1 && !extract) throw new IllegalArgumentException("Usage: file.pdf [--gemini]");
        byte[] bytes;
        try (var stream = Files.newInputStream(Path.of(args[0]))) {
            bytes = stream.readNBytes(PdfIngestor.MAX_BYTES + 1);
        }
        if (bytes.length > PdfIngestor.MAX_BYTES) throw new IllegalArgumentException("PDF exceeds 8 MiB.");
        var request = PdfRequest.newBuilder().setPdf(ByteString.copyFrom(bytes)).build();
        var channel = ManagedChannelBuilder.forAddress("127.0.0.1", ContractServer.PORT).usePlaintext().build();
        try {
            var client = ContractServiceGrpc.newBlockingStub(channel);
            if (extract) {
                var draft = client.withDeadlineAfter(135, TimeUnit.SECONDS).extractTerms(request);
                System.out.println("Draft for human review from " + draft.getModel());
                System.out.println(draft.getProposedTerms());
                for (var field : draft.getEvidenceList()) {
                    System.out.printf("%s (page %d): %s%n", field.getField(), field.getPageNumber(), field.getQuote());
                }
                System.out.println("Validation passed: " + draft.getValidation().getValid());
                for (var issue : draft.getValidation().getViolationsList()) {
                    System.out.println(issue.getField() + ": " + issue.getMessage());
                }
                return;
            }
            var result = client
                    .withDeadlineAfter(30, TimeUnit.SECONDS).ingestPdf(request);
            for (var page : result.getPagesList()) {
                System.out.printf("Page %d%n%s%n", page.getPageNumber(),
                        page.getText().isEmpty() ? "[No extractable text]" : page.getText());
            }
        } finally {
            channel.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
        }
    }
}
