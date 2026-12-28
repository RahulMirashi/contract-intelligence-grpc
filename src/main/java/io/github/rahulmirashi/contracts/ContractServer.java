package io.github.rahulmirashi.contracts;

import io.github.rahulmirashi.contracts.v1.*;
import java.sql.SQLException;
import io.grpc.StatusRuntimeException;
import io.grpc.Status;
import io.grpc.Server;
import io.grpc.ServerServiceDefinition;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import io.grpc.stub.StreamObserver;
import java.io.IOException;
import java.net.InetSocketAddress;

public final class ContractServer extends ContractServiceGrpc.ContractServiceImplBase {
    private final ContractStore store;

    private final GeminiClient gemini;

    private ContractServer(ContractStore store, GeminiClient gemini) {
        this.store = store;
        this.gemini = gemini;
    }

    @Override
    public void extractTerms(PdfRequest request, StreamObserver<ContractDraft> observer) {
        try {
            observer.onNext(extract(request));
            observer.onCompleted();
        } catch (StatusRuntimeException error) {
            observer.onError(error);
        }
    }

    private ContractDraft extract(PdfRequest request) {
        var audit = new ExtractionAudit(gemini == null ? null : gemini.model);
        try {
            if (gemini == null) {
                throw Status.FAILED_PRECONDITION.withDescription("Configure GEMINI_API_KEY on the server.")
                        .asRuntimeException();
            }
            var document = PdfIngestor.extract(request.getPdf());
            var draft = DraftMapper.map(document, gemini.extract(document, audit), gemini.model);
            audit.completed(draft);
            return draft;
        } catch (StatusRuntimeException error) {
            audit.code = error.getStatus().getCode();
            throw error;
        } finally {
            if (store != null) {
                try {
                    store.recordExtraction(audit);
                } catch (SQLException error) {
                    // Retrying extraction on a logging failure could consume quota twice.
                    System.err.println("Extraction audit write failed for " + audit.id);
                }
            }
        }
    }

    @Override
    public void ingestPdf(PdfRequest request, StreamObserver<ExtractedDocument> observer) {
        try {
            observer.onNext(PdfIngestor.extract(request.getPdf()));
            observer.onCompleted();
        } catch (StatusRuntimeException error) {
            observer.onError(error);
        }
    }

    @Override
    public void createContract(ContractTerms terms, StreamObserver<StoredContract> observer) {
        respond(observer, () -> store.create(terms));
    }

    @Override
    public void getContract(ContractKey key, StreamObserver<StoredContract> observer) {
        respond(observer, () -> store.get(key));
    }

    @Override
    public void reviseContract(RevisionRequest request, StreamObserver<StoredContract> observer) {
        respond(observer, () -> store.revise(request));
    }

    @Override
    public void reviewContract(ReviewRequest request, StreamObserver<StoredContract> observer) {
        respond(observer, () -> store.review(request));
    }

    private interface StorageCall {
        StoredContract run() throws SQLException;
    }

    private void respond(StreamObserver<StoredContract> observer, StorageCall call) {
        if (store == null) {
            observer.onError(Status.FAILED_PRECONDITION.withDescription("Storage is disabled. Configure CONTRACT_DB_URL.")
                    .asRuntimeException());
            return;
        }
        try {
            observer.onNext(call.run());
            observer.onCompleted();
        } catch (StatusRuntimeException error) {
            observer.onError(error);
        } catch (SQLException error) {
            System.err.println("Contract storage failure, SQLSTATE " + error.getSQLState());
            observer.onError(Status.INTERNAL.withDescription("Database operation failed.").asRuntimeException());
        }
    }

    static final int PORT = 50051;

    @Override
    public void validateTerms(ContractTerms request, StreamObserver<ValidationResult> observer) {
        observer.onNext(TermsValidator.validate(request));
        observer.onCompleted();
    }

    @Override
    public void calculatePayment(PaymentRequest request, StreamObserver<PaymentEstimate> observer) {
        PaymentEstimate estimate;
        try {
            estimate = PaymentCalculator.calculate(request);
        } catch (IllegalArgumentException ex) {
            observer.onError(Status.INVALID_ARGUMENT.withDescription(ex.getMessage()).asRuntimeException());
            return;
        }
        observer.onNext(estimate);
        observer.onCompleted();
    }

    static Server start(int port) throws IOException {
        return start(port, null);
    }

    static Server start(int port, ContractStore store) throws IOException {
        return start(port, store, null);
    }

    static Server start(int port, ContractStore store, GeminiClient gemini) throws IOException {
        return loopbackServer(port)
                .maxInboundMessageSize(PdfIngestor.MAX_BYTES + 1024)
                .addService(new ContractServer(store, gemini))
                .build().start();
    }

    static Server startPublicDemo(int maxRequestBytes) throws IOException {
        var methods = new ContractServer(null, null).bindService();
        var demo = ServerServiceDefinition.builder(ContractServiceGrpc.SERVICE_NAME)
                .addMethod(methods.getMethod(ContractServiceGrpc.getValidateTermsMethod().getFullMethodName()))
                .addMethod(methods.getMethod(ContractServiceGrpc.getCalculatePaymentMethod().getFullMethodName()))
                .build();
        return loopbackServer(0).maxInboundMessageSize(maxRequestBytes).addService(demo).build().start();
    }

    private static NettyServerBuilder loopbackServer(int port) {
        return NettyServerBuilder.forAddress(new InetSocketAddress("127.0.0.1", port));
    }

    public static void main(String[] args) throws IOException, InterruptedException, SQLException {
        var store = ContractStore.fromEnvironment();
        System.out.println(store == null ? "Storage disabled" : "PostgreSQL storage enabled");
        var gemini = GeminiClient.fromEnvironment();
        System.out.println(gemini == null ? "Gemini disabled" : "Gemini extraction enabled");
        Server server = start(PORT, store, gemini);
        Runtime.getRuntime().addShutdownHook(new Thread(server::shutdown));
        System.out.println("ContractService listening on 127.0.0.1:" + server.getPort());
        server.awaitTermination();
    }
}
