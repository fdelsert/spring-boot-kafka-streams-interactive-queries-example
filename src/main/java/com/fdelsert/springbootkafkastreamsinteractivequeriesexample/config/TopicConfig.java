package com.fdelsert.springbootkafkastreamsinteractivequeriesexample.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

@Configuration
public class TopicConfig {

    public static final String INPUT_TOPIC = "input-topic";
    public static final String OUTPUT_TOPIC = "output-topic";

    /**
     * Several partitions are required for the state store to be split across application instances,
     * which is what makes Interactive Queries routing between instances visible.
     */
    @Bean
    public NewTopic inputTopic(@Value("${app.topics.partitions}") int partitions) {
        return TopicBuilder.name(INPUT_TOPIC)
                .partitions(partitions)
                .build();
    }

    @Bean
    public NewTopic outputTopic(@Value("${app.topics.partitions}") int partitions) {
        return TopicBuilder.name(OUTPUT_TOPIC)
                .partitions(partitions)
                .build();
    }
}
