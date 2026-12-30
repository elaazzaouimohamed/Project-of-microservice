package eco.tp1.shipping.dashboard;

import eco.tp1.shipping.security.ShipmentAccess;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("dashboard")
public class DashboardController {
    private final ShipmentProjection projection;
    private final ShipmentAccess access;

    public DashboardController(ShipmentProjection projection, ShipmentAccess access) {
        this.projection = projection;
        this.access = access;
    }

    @GetMapping("/api/dashboard/shipping")
    public ShipmentProjection.Summary summary() {
        access.requireDashboard();
        return projection.summary();
    }
}
