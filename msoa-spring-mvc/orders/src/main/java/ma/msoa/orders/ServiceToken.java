package ma.msoa.orders;

import java.time.Instant;
import java.time.Duration;
import java.net.http.HttpClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
class ServiceToken {
    private final String endpoint;
    private final String clientId;
    private final String secret;
    private final RestClient client;
    private String token;
    private Instant expires = Instant.EPOCH;

    ServiceToken(@Value("${services.oauth.token-url:}") String endpoint,
                 @Value("${services.oauth.client-id:}") String clientId,
                 @Value("${services.oauth.client-secret:}") String secret) {
        this.endpoint = endpoint;
        this.clientId = clientId;
        this.secret = secret;
        var requestFactory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3)).build());
        requestFactory.setReadTimeout(Duration.ofSeconds(3));
        client = RestClient.builder().requestFactory(requestFactory).build();
    }

    synchronized String authorization(String fallback) {
        if (endpoint.isBlank()) {
            return fallback;
        }
        if (Instant.now().isBefore(expires)) {
            return token;
        }
        var form = new LinkedMultiValueMap<String, String>();
        form.add("grant_type", "client_credentials");
        form.add("client_id", clientId);
        form.add("client_secret", secret);
        try {
            Token response = client.post().uri(endpoint).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form).retrieve().body(Token.class);
            if (response == null || response.access_token() == null) {
                throw new ApiError(503, "Service authentication is unavailable.");
            }
            token = "Bearer " + response.access_token();
            expires = Instant.now().plusSeconds(Math.max(0, response.expires_in() - 15));
            return token;
        } catch (RestClientException error) {
            throw new ApiError(503, "Service authentication is unavailable.");
        }
    }

    private record Token(String access_token, long expires_in) {}
}
