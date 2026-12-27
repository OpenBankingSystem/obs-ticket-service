package ua.obs.ticket.realtime;

import io.grpc.ManagedChannel;
import io.grpc.netty.shaded.io.grpc.netty.GrpcSslContexts;
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;
import java.io.File;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLException;
import ua.obs.realtime.api.v1.EventIngressServiceGrpc;
import ua.obs.realtime.api.v1.PublishEventRequest;

public final class GrpcEventPublisher implements EventPublisher, AutoCloseable {
    private final ManagedChannel channel;
    private final EventIngressServiceGrpc.EventIngressServiceBlockingStub ingress;

    public GrpcEventPublisher(String target, String certificate, String privateKey, String ca) throws SSLException {
        if (target == null || target.isBlank() || certificate == null || certificate.isBlank()
                || privateKey == null || privateKey.isBlank() || ca == null || ca.isBlank()) {
            throw new IllegalArgumentException("Realtime target and all mTLS credential paths are required when enabled");
        }
        var tls = GrpcSslContexts.forClient().keyManager(new File(certificate), new File(privateKey))
                .trustManager(new File(ca)).build();
        channel = NettyChannelBuilder.forTarget(target).sslContext(tls).build();
        ingress = EventIngressServiceGrpc.newBlockingStub(channel);
    }

    @Override
    public void publish(PublishEventRequest event) {
        ingress.withDeadlineAfter(1500, TimeUnit.MILLISECONDS).publishEvent(event);
    }

    @Override
    public void close() {
        channel.shutdown();
        try {
            if (!channel.awaitTermination(5, TimeUnit.SECONDS)) channel.shutdownNow();
        } catch (InterruptedException interrupted) {
            channel.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
