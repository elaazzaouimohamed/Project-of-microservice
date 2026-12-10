package eco.tp1.shipping.config;

import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** Idempotently declares the durable shipping_requests queue in the lab profile (Section 15.2). */
@Configuration
@Profile("lab")
public class RabbitConfig {

    @Bean
    public Queue shippingRequestsQueue(@Value("${shipping.rabbitmq.queue:shipping_requests}") String queueName) {
        return QueueBuilder.durable(queueName).build();
    }
}
