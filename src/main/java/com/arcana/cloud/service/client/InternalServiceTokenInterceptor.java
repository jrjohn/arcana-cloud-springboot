package com.arcana.cloud.service.client;

import com.arcana.cloud.security.InternalServiceToken;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;

import java.io.IOException;

/** Adds the shared service token to outbound calls to the service layer's /internal API. */
public class InternalServiceTokenInterceptor implements ClientHttpRequestInterceptor {

    private final InternalServiceToken token;

    public InternalServiceTokenInterceptor(InternalServiceToken token) {
        this.token = token;
    }

    @Override
    public ClientHttpResponse intercept(HttpRequest request, byte[] body,
                                        ClientHttpRequestExecution execution) throws IOException {
        request.getHeaders().set(InternalServiceToken.HEADER, token.value());
        return execution.execute(request, body);
    }
}
