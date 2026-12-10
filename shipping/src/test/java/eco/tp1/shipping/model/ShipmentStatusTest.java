package eco.tp1.shipping.model;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ShipmentStatusTest {

    @Test
    void allowedTransitionsMatchContract() {
        assertThat(ShipmentStatus.PREPARING.canTransitionTo(ShipmentStatus.SHIPPED)).isTrue();
        assertThat(ShipmentStatus.PREPARING.canTransitionTo(ShipmentStatus.CANCELLED)).isTrue();
        assertThat(ShipmentStatus.PREPARING.canTransitionTo(ShipmentStatus.IN_TRANSIT)).isFalse();
        assertThat(ShipmentStatus.PREPARING.canTransitionTo(ShipmentStatus.DELIVERED)).isFalse();

        assertThat(ShipmentStatus.SHIPPED.canTransitionTo(ShipmentStatus.IN_TRANSIT)).isTrue();
        assertThat(ShipmentStatus.SHIPPED.canTransitionTo(ShipmentStatus.DELIVERED)).isFalse();
        assertThat(ShipmentStatus.SHIPPED.canTransitionTo(ShipmentStatus.CANCELLED)).isFalse();

        assertThat(ShipmentStatus.IN_TRANSIT.canTransitionTo(ShipmentStatus.DELIVERED)).isTrue();
        assertThat(ShipmentStatus.IN_TRANSIT.canTransitionTo(ShipmentStatus.CANCELLED)).isFalse();

        assertThat(ShipmentStatus.DELIVERED.allowedNext()).isEmpty();
        assertThat(ShipmentStatus.CANCELLED.allowedNext()).isEmpty();
    }
}
