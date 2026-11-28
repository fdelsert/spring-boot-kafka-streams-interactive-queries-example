package com.fdelsert.interactivequeries;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.kafka.annotation.EnableKafkaStreams;

@SpringBootApplication
@EnableKafkaStreams
public class InteractiveQueriesApplication {

    public static void main(String[] args) {
        SpringApplication.run(InteractiveQueriesApplication.class, args);
    }

}
