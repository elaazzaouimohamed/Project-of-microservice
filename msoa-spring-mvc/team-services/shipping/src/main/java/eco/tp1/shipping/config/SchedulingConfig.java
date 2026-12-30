package eco.tp1.shipping.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@Profile("lab")
@EnableScheduling
@ConditionalOnProperty(name = "shipping.events.scheduling.enabled", havingValue = "true", matchIfMissing = true)
public class SchedulingConfig {
}
