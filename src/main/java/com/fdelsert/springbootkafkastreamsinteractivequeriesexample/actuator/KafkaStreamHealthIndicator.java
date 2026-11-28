package com.fdelsert.springbootkafkastreamsinteractivequeriesexample.actuator;

import java.util.Optional;

import org.apache.kafka.streams.KafkaStreams;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.kafka.config.StreamsBuilderFactoryBean;
import org.springframework.stereotype.Component;

@Component
public class KafkaStreamHealthIndicator implements HealthIndicator {

    private final StreamsBuilderFactoryBean factoryBean;

    public KafkaStreamHealthIndicator(StreamsBuilderFactoryBean factoryBean) {
        this.factoryBean = factoryBean;
    }

    @Override
    public Health health() {
        KafkaStreams.State kafkaStreamsState =
                Optional.ofNullable(factoryBean.getKafkaStreams())
                        .map(KafkaStreams::state)
                        .orElse(KafkaStreams.State.NOT_RUNNING);

        // CREATED, RUNNING or REBALANCING
        boolean up = kafkaStreamsState == KafkaStreams.State.CREATED || kafkaStreamsState.isRunningOrRebalancing();

        // otherwise ERROR, NOT_RUNNING, PENDING_SHUTDOWN, PENDING_ERROR
        return (up ? Health.up() : Health.down())
                .withDetail("state", kafkaStreamsState.name())
                .build();
    }
}
