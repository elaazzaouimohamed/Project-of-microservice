package ma.msoa.orders;

import ma.msoa.common.ContractErrorController;
import ma.msoa.common.HealthController;
import ma.msoa.common.SecurityConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@Import({SecurityConfiguration.class, HealthController.class, ContractErrorController.class})
@EnableScheduling
public class Application {
    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }
}
