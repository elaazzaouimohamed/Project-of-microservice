package eco.tp1.order.client;

import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.net.http.HttpClient;
import java.time.Duration;

/** Shared helpers for the REST clients that call the other microservices. */
final class ServiceClientSupport {

    private ServiceClientSupport() {
    }

    /** JDK HttpClient: supports PATCH (unlike HttpURLConnection) and enforces timeouts. */
    static RestClient build(String baseUrl, long timeoutMs) {
        HttpClient httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofMillis(timeoutMs))
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofMillis(timeoutMs));
        return RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
    }

    /** Authorization header of the current incoming request, forwarded to downstream services (or null). */
    static String currentAuthorization() {
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        if (attrs instanceof ServletRequestAttributes servlet) {
            return servlet.getRequest().getHeader("Authorization");
        }
        return null;
    }
}
