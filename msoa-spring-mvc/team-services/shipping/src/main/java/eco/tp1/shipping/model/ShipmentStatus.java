package eco.tp1.shipping.model;

import java.util.EnumSet;
import java.util.Set;

public enum ShipmentStatus {
    PREPARING, SHIPPED, IN_TRANSIT, DELIVERED, CANCELLED;

    /** Allowed transitions: PREPARING -> SHIPPED|CANCELLED, SHIPPED -> IN_TRANSIT, IN_TRANSIT -> DELIVERED. */
    public Set<ShipmentStatus> allowedNext() {
        return switch (this) {
            case PREPARING -> EnumSet.of(SHIPPED, CANCELLED);
            case SHIPPED -> EnumSet.of(IN_TRANSIT);
            case IN_TRANSIT -> EnumSet.of(DELIVERED);
            case DELIVERED, CANCELLED -> EnumSet.noneOf(ShipmentStatus.class);
        };
    }

    public boolean canTransitionTo(ShipmentStatus next) {
        return allowedNext().contains(next);
    }
}
