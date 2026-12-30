package eco.tp1.shipping.client;

import com.sun.net.httpserver.*;
import eco.tp1.shipping.exception.ApiException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.ssl.SslBundle;
import org.springframework.boot.ssl.SslBundles;

import javax.net.ssl.*;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.Certificate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class OrdersMtlsTest {
    @TempDir Path dir;
    private static final String PASSWORD = "temporary-test";

    private KeyStore identity(String name) throws Exception {
        Path file = dir.resolve(name + ".p12");
        String suffix = System.getProperty("os.name").startsWith("Windows") ? ".exe" : "";
        Process process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "keytool" + suffix).toString(),
                "-genkeypair", "-alias", name, "-keyalg", "RSA", "-dname", "CN=" + name,
                "-ext", "SAN=IP:127.0.0.1", "-validity", "1", "-storetype", "PKCS12",
                "-keystore", file.toString(), "-storepass", PASSWORD).redirectErrorStream(true).start();
        String log = new String(process.getInputStream().readAllBytes());
        assertEquals(0, process.waitFor(), log);
        var store = KeyStore.getInstance("PKCS12");
        try (var in = Files.newInputStream(file)) { store.load(in, PASSWORD.toCharArray()); }
        return store;
    }

    private SSLContext context(KeyStore keys, Certificate peer) throws Exception {
        KeyStore trust = KeyStore.getInstance("PKCS12");
        trust.load(null, null);
        trust.setCertificateEntry("peer", peer);
        var tm = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tm.init(trust);
        var km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        km.init(keys, PASSWORD.toCharArray());
        var context = SSLContext.getInstance("TLS");
        context.init(km.getKeyManagers(), tm.getTrustManagers(), null);
        return context;
    }

    private OrdersClient client(String url, SSLContext context) {
        var bundles = mock(SslBundles.class);
        var bundle = mock(SslBundle.class);
        when(bundles.getBundle("orders")).thenReturn(bundle);
        when(bundle.createSslContext()).thenReturn(context);
        return new OrdersClient(url, 5000, bundles, true);
    }

    @Test void ordersRequiresTrustedShippingCertificate() throws Exception {
        var orders = identity("orders");
        var shipping = identity("shipping");
        var other = identity("other");
        var server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setHttpsConfigurator(new HttpsConfigurator(context(orders, shipping.getCertificate("shipping"))) {
            @Override public void configure(HttpsParameters params) {
                SSLParameters tls = getSSLContext().getDefaultSSLParameters();
                tls.setNeedClientAuth(true);
                params.setSSLParameters(tls);
            }
        });
        server.createContext("/api/orders/1", exchange -> {
            byte[] body = "{\"status\":\"PAID\"}".getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (var out = exchange.getResponseBody()) { out.write(body); }
        });
        server.start();
        try {
            var cert = orders.getCertificate("orders");
            String url = "https://127.0.0.1:" + server.getAddress().getPort();
            assertEquals("PAID", client(url, context(shipping, cert)).getOrderStatus("1"));
            assertThrows(ApiException.class, () -> client(url, context(null, cert)).getOrderStatus("1"));
            assertThrows(ApiException.class, () -> client(url, context(other, cert)).getOrderStatus("1"));
            assertThrows(IllegalStateException.class, () -> client("http://127.0.0.1", context(shipping, cert)));
        } finally {
            server.stop(0);
        }
    }
}
