package ma.msoa.gateway;

import ma.msoa.common.ContractErrorController;
import ma.msoa.common.HealthController;
import ma.msoa.common.SecurityConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;

@SpringBootApplication
@Import({SecurityConfiguration.class, HealthController.class, ContractErrorController.class})
public class Application {
    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }
}
