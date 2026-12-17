package com.portfolio.order;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Order Orchestration application entry point.
 *
 * <p>Exposes {@code /actuator/health} (Spring Boot Actuator). OpenAPI docs are available
 * via SpringDoc at {@code /v3/api-docs} and {@code /swagger-ui.html}.
 *
 * <p>Component scan, entity scanning and JPA repository scanning cover {@code com.portfolio}
 * so bounded contexts such as {@code com.portfolio.payment} are registered as beans.
 *
 * @see <a href="https://localhost:8080/actuator/health">Health endpoint</a>
 */
@SpringBootApplication(scanBasePackages = "com.portfolio")
@EntityScan(basePackages = "com.portfolio")
@EnableJpaRepositories(basePackages = "com.portfolio")
@EnableScheduling
public class OrderApplication {

    public static void main(String[] args) {
        SpringApplication.run(OrderApplication.class, args);
    }
}
