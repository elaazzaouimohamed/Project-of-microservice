package eco.tp1.shipping.client;

import com.sun.net.httpserver.HttpServer;
import eco.tp1.shipping.exception.ApiException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ServiceClientsTest {
    private HttpServer server;
    private String url;
    private int responseStatus = 200;
    private String responseBody = "{\"status\":\"PAID\"}";
    private final AtomicReference<String> authorization = new AtomicReference<>();
    private final AtomicReference<String> method = new AtomicReference<>();
    private final AtomicReference<String> body = new AtomicReference<>();

    @BeforeEach
    void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            method.set(exchange.getRequestMethod());
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(responseStatus, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        url = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stopServer() {
        RequestContextHolder.resetRequestAttributes();
        server.stop(0);
    }

    @Test
    void ordersPropagatesBearerAndSendsPatch() {
        var request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer customer-token");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        var client = new OrdersClient(url, 1000);
        assertThat(client.getOrderStatus("order-1")).isEqualTo("PAID");
        assertThat(authorization.get()).isEqualTo("Bearer customer-token");
        client.updateOrderStatus("order-1", "SHIPPED");
        assertThat(method.get()).isEqualTo("PATCH");
        assertThat(body.get()).isEqualTo("{\"status\":\"SHIPPED\"}");
        assertThat(authorization.get()).isEqualTo("Bearer customer-token");
    }

    @Test
    void ordersMapsMissingInvalidAndUnavailableResponses() {
        var client = new OrdersClient(url, 300);
        responseStatus = 404;
        assertStatus(() -> client.getOrderStatus("missing"), 404);
        responseStatus = 500;
        assertStatus(() -> client.getOrderStatus("order"), 502);
        responseStatus = 200;
        for (String invalid : new String[]{"{", "{}", "{\"status\":42}", "{\"status\":\"BOGUS\"}"}) {
            responseBody = invalid;
            assertStatus(() -> client.getOrderStatus("order"), 502);
        }
        server.stop(0);
        assertStatus(() -> client.getOrderStatus("order"), 503);
        assertStatus(() -> client.updateOrderStatus("order", "SHIPPED"), 503);
    }

    @Test
    void ordersRejectedStatusUpdateIs502() {
        responseStatus = 409;
        assertStatus(() -> new OrdersClient(url, 1000).updateOrderStatus("order", "SHIPPED"), 502);
    }

    @Test
    void authValidatesTokenAndForwardsIt() {
        responseBody = "{\"id\":\"user-1\",\"name\":\"Hajar\"}";
        var client = new AuthClient(url, 1000);
        client.requireUser("Bearer valid-token");
        assertThat(authorization.get()).isEqualTo("Bearer valid-token");
        for (String missing : new String[]{null, "", "Basic abc", "Bearer ", "Bearer a b"}) {
            assertStatus(() -> client.requireUser(missing), 401);
        }
        responseStatus = 401;
        assertStatus(() -> client.requireUser("Bearer expired-token"), 401);
    }

    @Test
    void authFailsClosedOnInvalidResponseOrOutage() {
        var client = new AuthClient(url, 300);
        responseBody = "{}";
        assertStatus(() -> client.requireUser("Bearer token"), 502);
        server.stop(0);
        assertStatus(() -> client.requireUser("Bearer token"), 503);
    }

    private static void assertStatus(Runnable action, int status) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ApiException.class,
                ex -> assertThat(ex.getStatus().value()).isEqualTo(status));
    }
}
