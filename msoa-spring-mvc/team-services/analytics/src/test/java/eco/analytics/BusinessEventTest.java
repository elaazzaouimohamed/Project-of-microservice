package eco.analytics;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;
import java.math.BigDecimal;
import static org.junit.jupiter.api.Assertions.*;

class BusinessEventTest {
    private final JsonMapper mapper = new JsonMapper();
    private static final String PAYMENT = """
        {"eventId":"evt-002","type":"PaymentSucceeded","orderId":"demo-1",
         "occurredAt":"2026-11-19T09:35:10Z","paymentId":"pay-1","amount":19.75,"method":"CARD"}
        """;

    @Test void preservesExactPayment() {
        var e = BusinessEvent.parse(mapper,"payments",PAYMENT);
        assertEquals("evt-002", e.id());
        assertEquals(new BigDecimal("19.75"),e.revenue());
    }

    @Test void orderPaidDoesNotDuplicateRevenue() {
        var e = BusinessEvent.parse(mapper,"orders",PAYMENT.replace("PaymentSucceeded","OrderPaid").replace("amount","total"));
        assertEquals(BigDecimal.ZERO,e.revenue());
    }

    @Test void rejectsWrongTopic() {
        assertThrows(IllegalArgumentException.class,()->BusinessEvent.parse(mapper,"shipments",PAYMENT));
    }

    @ParameterizedTest
    @ValueSource(strings={"-1","0.001","null","\"121\"","10000000000"})
    void rejectsBadAmounts(String amount) {
        assertThrows(IllegalArgumentException.class,()->BusinessEvent.parse(mapper,"payments",PAYMENT.replace("19.75",amount)));
    }

    @ParameterizedTest
    @ValueSource(strings={"", "bad", "{}", "null", "[]"})
    void rejectsMalformedInput(String data) {
        assertThrows(IllegalArgumentException.class,()->BusinessEvent.parse(mapper,"payments",data));
    }

    @Test void validatesTime() {
        assertThrows(IllegalArgumentException.class,()->BusinessEvent.parse(mapper,"payments",PAYMENT.replace("T09","T99")));
    }

    @Test void rejectsIncompleteShipment() {
        var bad = PAYMENT.replace("PaymentSucceeded","ShipmentCreated");
        assertThrows(IllegalArgumentException.class,()->BusinessEvent.parse(mapper,"shipments",bad));
    }
}
