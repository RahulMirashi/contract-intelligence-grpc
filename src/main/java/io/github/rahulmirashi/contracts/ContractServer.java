package io.github.rahulmirashi.contracts;

import io.github.rahulmirashi.contracts.v1.ContractServiceGrpc;
import io.github.rahulmirashi.contracts.v1.ContractTerms;
import io.github.rahulmirashi.contracts.v1.ValidationResult;
import io.github.rahulmirashi.contracts.v1.PaymentRequest;
import io.github.rahulmirashi.contracts.v1.PaymentEstimate;
import io.grpc.Status;
import io.grpc.Server;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import io.grpc.stub.StreamObserver;
import java.io.IOException;
import java.net.InetSocketAddress;

public final class ContractServer extends ContractServiceGrpc.ContractServiceImplBase {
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
        return NettyServerBuilder.forAddress(new InetSocketAddress("127.0.0.1", port))
                .addService(new ContractServer())
                .build().start();
    }

    public static void main(String[] args) throws IOException, InterruptedException {
        Server server = start(PORT);
        Runtime.getRuntime().addShutdownHook(new Thread(server::shutdown));
        System.out.println("ContractService listening on 127.0.0.1:" + server.getPort());
        server.awaitTermination();
    }
}
