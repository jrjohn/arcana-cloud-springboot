package com.arcana.cloud.service.client;

import com.arcana.cloud.config.GrpcConfig;
import com.arcana.cloud.dto.request.LoginRequest;
import com.arcana.cloud.exception.ServiceUnavailableException;
import com.arcana.cloud.grpc.AuthResponse;
import com.arcana.cloud.grpc.AuthServiceGrpc;
import com.arcana.cloud.grpc.ExistsByUsernameRequest;
import com.arcana.cloud.grpc.ExistsResponse;
import com.arcana.cloud.grpc.ListUsersRequest;
import com.arcana.cloud.grpc.ListUsersResponse;
import com.arcana.cloud.grpc.PageInfo;
import com.arcana.cloud.grpc.UserServiceGrpc;
import com.arcana.cloud.repository.impl.grpc.GrpcUserRepositoryImpl;
import io.grpc.Server;
import io.grpc.StatusRuntimeException;
import io.grpc.netty.shaded.io.grpc.netty.GrpcSslContexts;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import io.grpc.netty.shaded.io.netty.handler.ssl.ClientAuth;
import io.grpc.netty.shaded.io.netty.handler.ssl.SslContextBuilder;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Every gRPC client between the layers follows {@code grpc.client.tls.*}. The clients are created by Spring
 * as in the controller and service layers and call a real server on localhost.
 */
class GrpcClientTlsTest {

    private static final String TLS = "src/test/resources/tls/";
    private static final String TLS_ON = "grpc.client.tls.enabled=true";
    private static final String TRUST = "grpc.client.tls.trust-cert-path=" + TLS + "layers-ca.pem";
    private static final String CLIENT_CERT = "grpc.client.tls.client-cert-path=" + TLS + "layers.pem";
    private static final String CLIENT_KEY = "grpc.client.tls.client-key-path=" + TLS + "layers.key";

    private final AtomicInteger received = new AtomicInteger();
    private Server server;

    @AfterEach
    void stopServer() {
        server.shutdownNow();
    }

    @Test
    void refusesAPlaintextServer() throws IOException {
        startServer(null, ClientAuth.NONE);

        assertEveryClientIsRefused(TLS_ON, TRUST);
    }

    @ParameterizedTest
    @ValueSource(strings = {"unknown", "layers-other-host"})
    void refusesAServerWithAWrongCertificate(String certificate) throws IOException {
        startServer(certificate, ClientAuth.NONE);

        assertEveryClientIsRefused(TLS_ON, TRUST);
    }

    @Test
    void refusesACertificateOutsideTheDefaultTrustStore() throws IOException {
        startServer("layers", ClientAuth.NONE);

        assertEveryClientIsRefused(TLS_ON);
    }

    @Test
    void talksToTheRightServer() throws IOException {
        startServer("layers", ClientAuth.NONE);

        assertEveryClientWorks(TLS_ON, TRUST);
    }

    @Test
    void mutualTlsNeedsTheClientCertificate() throws IOException {
        startServer("layers", ClientAuth.REQUIRE);

        assertEveryClientIsRefused(TLS_ON, TRUST);
        assertEveryClientWorks(TLS_ON, TRUST, CLIENT_CERT, CLIENT_KEY);
    }

    @Test
    void withoutTlsPlaintextStillWorks() throws IOException {
        startServer(null, ClientAuth.NONE);

        assertEveryClientWorks();
    }

    private void assertEveryClientWorks(String... tls) {
        received.set(0);
        controllerLayer(tls).run(context -> {
            assertThat(context.getBean(GrpcAuthServiceClient.class).login(login()).getAccessToken()).isEqualTo("token");
            assertThat(context.getBean(GrpcUserServiceClient.class).existsByUsername("alice")).isTrue();
        });
        serviceLayer(tls).run(context ->
            assertThat(context.getBean(GrpcUserRepositoryImpl.class).count()).isEqualTo(1));
        assertThat(received).hasValue(3);
    }

    private void assertEveryClientIsRefused(String... tls) {
        received.set(0);
        controllerLayer(tls).run(context -> {
            GrpcAuthServiceClient auth = context.getBean(GrpcAuthServiceClient.class);
            GrpcUserServiceClient users = context.getBean(GrpcUserServiceClient.class);
            LoginRequest login = login();
            assertThatThrownBy(() -> auth.login(login)).isInstanceOf(ServiceUnavailableException.class);
            assertThatThrownBy(() -> users.existsByUsername("alice")).isInstanceOf(ServiceUnavailableException.class);
        });
        serviceLayer(tls).run(context -> {
            GrpcUserRepositoryImpl users = context.getBean(GrpcUserRepositoryImpl.class);
            assertThatThrownBy(users::count).isInstanceOf(StatusRuntimeException.class);
        });
        assertThat(received).as("requests that reached the server").hasValue(0);
    }

    private static LoginRequest login() {
        return new LoginRequest("alice", "secret");
    }

    private ApplicationContextRunner controllerLayer(String... tls) {
        return new ApplicationContextRunner()
            .withPropertyValues("communication.protocol=grpc", "deployment.layer=controller",
                "service.grpc.url=localhost:" + server.getPort())
            .withPropertyValues(tls)
            .withUserConfiguration(GrpcConfig.class, GrpcAuthServiceClient.class, GrpcUserServiceClient.class);
    }

    private ApplicationContextRunner serviceLayer(String... tls) {
        return new ApplicationContextRunner()
            .withPropertyValues("deployment.layer=service", "repository.mode=grpc",
                "repository.grpc.url=localhost:" + server.getPort())
            .withPropertyValues(tls)
            .withUserConfiguration(GrpcConfig.class, GrpcUserRepositoryImpl.class);
    }

    private void startServer(String certificate, ClientAuth clientAuth) throws IOException {
        NettyServerBuilder builder = NettyServerBuilder.forPort(0).addService(auth()).addService(users());
        if (certificate != null) {
            builder.sslContext(GrpcSslContexts.configure(
                    SslContextBuilder.forServer(new File(TLS + certificate + ".pem"), new File(TLS + certificate + ".key")))
                .trustManager(new File(TLS + "layers-ca.pem"))
                .clientAuth(clientAuth)
                .build());
        }
        server = builder.build().start();
    }

    private AuthServiceGrpc.AuthServiceImplBase auth() {
        return new AuthServiceGrpc.AuthServiceImplBase() {
            @Override
            public void login(com.arcana.cloud.grpc.LoginRequest request, StreamObserver<AuthResponse> observer) {
                received.incrementAndGet();
                observer.onNext(AuthResponse.newBuilder().setAccessToken("token").build());
                observer.onCompleted();
            }
        };
    }

    private UserServiceGrpc.UserServiceImplBase users() {
        return new UserServiceGrpc.UserServiceImplBase() {
            @Override
            public void existsByUsername(ExistsByUsernameRequest request, StreamObserver<ExistsResponse> observer) {
                received.incrementAndGet();
                observer.onNext(ExistsResponse.newBuilder().setExists(true).build());
                observer.onCompleted();
            }

            @Override
            public void listUsers(ListUsersRequest request, StreamObserver<ListUsersResponse> observer) {
                received.incrementAndGet();
                observer.onNext(ListUsersResponse.newBuilder().setPageInfo(PageInfo.newBuilder().setTotalElements(1)).build());
                observer.onCompleted();
            }
        };
    }
}
