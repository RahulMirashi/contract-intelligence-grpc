package io.github.rahulmirashi.contracts;

import com.google.protobuf.ByteString;
import io.github.rahulmirashi.contracts.v1.ContractServiceGrpc;
import io.github.rahulmirashi.contracts.v1.PdfRequest;
import io.grpc.*;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.encryption.*;
import org.apache.pdfbox.pdmodel.font.*;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;

class PdfIngestorTest {
    private static ByteString pdf(boolean encrypted, String... pages) throws IOException {
        try (var doc = new PDDocument()) {
            var font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            for (var line : pages) {
                var page = new PDPage();
                doc.addPage(page);
                if (line == null) continue;
                try (var out = new PDPageContentStream(doc, page)) {
                    out.beginText();
                    out.setFont(font, 12);
                    out.newLineAtOffset(50, 720);
                    out.showText(line);
                    out.endText();
                }
            }
            if (encrypted) doc.protect(new StandardProtectionPolicy("owner", "reader", new AccessPermission()));
            var buffer = new ByteArrayOutputStream();
            doc.save(buffer);
            return ByteString.copyFrom(buffer.toByteArray());
        }
    }

    @Test
    void returnsSourcePagesOverGrpcWithoutDatabase() throws Exception {
        var bytes = pdf(false, "Example Music - Licence agreement", null, "Revenue share: 65% of eligible USD revenue.");
        Files.write(Path.of("target", "example-contract.pdf"), bytes.toByteArray());
        var server = ContractServer.start(0);
        var channel = ManagedChannelBuilder.forAddress("127.0.0.1", server.getPort()).usePlaintext().build();
        try {
            var client = ContractServiceGrpc.newBlockingStub(channel).withDeadlineAfter(15, TimeUnit.SECONDS);
            var result = client.ingestPdf(PdfRequest.newBuilder().setPdf(bytes).build());
            assertEquals(3, result.getPagesCount());
            assertEquals("Example Music - Licence agreement", result.getPages(0).getText());
            assertEquals("", result.getPages(1).getText());
            assertEquals(3, result.getPages(2).getPageNumber());
            assertEquals("Revenue share: 65% of eligible USD revenue.", result.getPages(2).getText());
            var error = assertThrows(StatusRuntimeException.class, () -> client.ingestPdf(PdfRequest.getDefaultInstance()));
            assertEquals(Status.Code.INVALID_ARGUMENT, error.getStatus().getCode());
        } finally {
            channel.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
            server.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    @Test void refusesInvalidFiles() {
        reject(ByteString.EMPTY, Status.Code.INVALID_ARGUMENT);
        reject(ByteString.copyFromUtf8("not a document"), Status.Code.INVALID_ARGUMENT);
    }

    @Test void refusesEncryptedDocuments() throws Exception {
        reject(pdf(true, "Confidential"), Status.Code.FAILED_PRECONDITION);
    }

    @Test void flagsDocumentsWithoutText() throws Exception {
        reject(pdf(false, null, null), Status.Code.FAILED_PRECONDITION);
    }

    @Test void enforcesPageLimit() throws Exception {
        reject(pdf(false, new String[PdfIngestor.MAX_PAGES + 1]), Status.Code.RESOURCE_EXHAUSTED);
    }

    @Test void enforcesByteLimit() {
        reject(ByteString.copyFrom(new byte[PdfIngestor.MAX_BYTES + 1]), Status.Code.RESOURCE_EXHAUSTED);
    }

    @Test void limitsTotalOutputAcrossPages() {
        var writer = new PdfIngestor.PageWriter(2);
        writer.selectPage(1);
        writer.write(new char[PdfIngestor.MAX_CHARS], 0, PdfIngestor.MAX_CHARS);
        writer.selectPage(2);
        var error = assertThrows(StatusRuntimeException.class, () -> writer.write(new char[1], 0, 1));
        assertEquals(Status.Code.RESOURCE_EXHAUSTED, error.getStatus().getCode());
    }

    private static void reject(ByteString pdf, Status.Code expected) {
        var error = assertThrows(StatusRuntimeException.class, () -> PdfIngestor.extract(pdf));
        assertEquals(expected, error.getStatus().getCode());
    }
}
