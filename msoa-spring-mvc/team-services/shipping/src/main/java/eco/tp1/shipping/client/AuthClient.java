package eco.tp1.shipping.client;

import eco.tp1.shipping.exception.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;

/** Validates the token with Auth's public contract, without sharing its database or signing key. */
@Component
public class AuthClient {
    private final RestClient client;

    public AuthClient(@Value("${services.auth.url}") String url,
                      @Value("${services.timeout-ms}") long timeoutMs) {
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(timeoutMs)).build());
        factory.setReadTimeout(Duration.ofMillis(timeoutMs));
        client = RestClient.builder().baseUrl(url).requestFactory(factory).build();
    }

    public void requireUser(String authorization) {
        if (authorization == null || !authorization.matches("(?i)Bearer [^\\s]+")) {
            throw unauthorized();
        }
        try {
            Map<?, ?> user = client.get().uri("/api/auth/me")
                    .header("Authorization", authorization).retrieve().body(Map.class);
            if (user == null || !(user.get("id") instanceof String id) || id.isBlank()) {
                throw ApiException.badGateway("Invalid response from Auth service.");
            }
        } catch (HttpClientErrorException.Unauthorized ex) {
            throw unauthorized();
        } catch (ResourceAccessException ex) {
            throw ApiException.unavailable("Auth service is unavailable.");
        } catch (RestClientException ex) {
            throw ApiException.badGateway("Invalid response from Auth service.");
        }
    }

    private static ApiException unauthorized() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "Invalid or missing token.");
    }
}
