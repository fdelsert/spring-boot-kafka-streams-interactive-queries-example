package com.fdelsert.springbootkafkastreamsinteractivequeriesexample;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.kafka.ConfluentKafkaContainer;

/**
 * Kafka broker for integration tests. {@link ServiceConnection} wires its address into the Spring Kafka
 * (and Kafka Streams) bootstrap servers.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    @Bean
    @ServiceConnection
    ConfluentKafkaContainer kafkaContainer() {
        return new ConfluentKafkaContainer("confluentinc/cp-kafka:8.4.1");
    }
}
