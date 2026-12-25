package com.arcana.cloud.service.impl;

import com.arcana.cloud.service.PluginProxyService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.util.Locale;
import java.util.Set;

@Slf4j
@Service
@ConditionalOnProperty(name = "communication.protocol", havingValue = "http")
@ConditionalOnExpression("'${deployment.layer:}' == 'controller'")
public class PluginProxyServiceImpl implements PluginProxyService {

    private static final Set<String> HOP_BY_HOP_HEADERS = Set.of(
        "connection", "keep-alive", "proxy-authenticate", "proxy-authorization",
        "te", "trailers", "transfer-encoding", "upgrade", "host");

    private final RestTemplate restTemplate;
    private final String serviceLayerUrl;

    public PluginProxyServiceImpl(RestTemplate restTemplate,
                                  @Value("${service.http.url:http://localhost:8081}") String serviceLayerUrl) {
        this.restTemplate = restTemplate;
        this.serviceLayerUrl = serviceLayerUrl.endsWith("/")
            ? serviceLayerUrl.substring(0, serviceLayerUrl.length() - 1)
            : serviceLayerUrl;
    }

    @Override
    public ResponseEntity<String> forward(PluginRequest request) {
        String targetUrl = targetUrl(request);
        log.debug("Proxying {} to {}", request.method(), targetUrl);
        try {
            ResponseEntity<String> response = restTemplate.exchange(
                targetUrl,
                request.method(),
                new HttpEntity<>(request.body(), withoutHopByHop(request.headers())),
                String.class);
            return ResponseEntity
                .status(response.getStatusCode())
                .headers(withoutHopByHop(response.getHeaders()))
                .body(response.getBody());
        } catch (RestClientException e) {
            // The cause names the internal address, so it goes to the log and not to the client.
            log.error("Failed to proxy request to plugin {}", request.pluginKey(), e);
            return ResponseEntity
                .status(HttpStatus.BAD_GATEWAY)
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"success\":false,\"error\":\"Failed to reach plugin service\"}");
        }
    }

    private String targetUrl(PluginRequest request) {
        String query = request.query() == null || request.query().isEmpty() ? "" : "?" + request.query();
        return serviceLayerUrl + "/api/v1/plugins/" + request.pluginKey() + request.path() + query;
    }

    private static HttpHeaders withoutHopByHop(HttpHeaders headers) {
        HttpHeaders filtered = new HttpHeaders();
        headers.forEach((name, values) -> {
            if (!HOP_BY_HOP_HEADERS.contains(name.toLowerCase(Locale.ROOT))) {
                filtered.addAll(name, values);
            }
        });
        return filtered;
    }
}
