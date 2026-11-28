package com.fdelsert.springbootkafkastreamsinteractivequeriesexample.processor;

import static com.fdelsert.springbootkafkastreamsinteractivequeriesexample.config.TopicConfig.INPUT_TOPIC;
import static com.fdelsert.springbootkafkastreamsinteractivequeriesexample.config.TopicConfig.OUTPUT_TOPIC;
import static com.fdelsert.springbootkafkastreamsinteractivequeriesexample.processor.StreamProcessor.USER_TABLE;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.Properties;

import example.avro.User;
import io.confluent.kafka.serializers.AbstractKafkaSchemaSerDeConfig;
import io.confluent.kafka.streams.serdes.avro.SpecificAvroSerde;
import org.apache.kafka.common.serialization.Serdes;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.apache.kafka.streams.StreamsBuilder;
import org.apache.kafka.streams.StreamsConfig;
import org.apache.kafka.streams.TestInputTopic;
import org.apache.kafka.streams.TestOutputTopic;
import org.apache.kafka.streams.TopologyTestDriver;
import org.apache.kafka.streams.state.KeyValueStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Topology unit test: no broker, no schema registry (mock).
 */
class KafkaStreamsTest {

    private static final String MOCK_SCHEMA_REGISTRY_URL = "mock://kafka-streams-test";

    private TopologyTestDriver testDriver;
    private TestInputTopic<String, User> inputTopic;
    private TestOutputTopic<String, User> outputTopic;
    private KeyValueStore<String, User> userTable;

    @BeforeEach
    void setup() {
        Properties props = new Properties();
        props.put(StreamsConfig.APPLICATION_ID_CONFIG, "test");
        props.put(StreamsConfig.BOOTSTRAP_SERVERS_CONFIG, "dummy:1234");
        props.put(StreamsConfig.DEFAULT_KEY_SERDE_CLASS_CONFIG, Serdes.StringSerde.class);
        props.put(StreamsConfig.DEFAULT_VALUE_SERDE_CLASS_CONFIG, SpecificAvroSerde.class);
        props.put(AbstractKafkaSchemaSerDeConfig.SCHEMA_REGISTRY_URL_CONFIG, MOCK_SCHEMA_REGISTRY_URL);

        StreamsBuilder streamsBuilder = new StreamsBuilder();
        StreamProcessor.buildStream(streamsBuilder);
        testDriver = new TopologyTestDriver(streamsBuilder.build(), props);

        var userSerde = new SpecificAvroSerde<User>();
        userSerde.configure(Map.of(AbstractKafkaSchemaSerDeConfig.SCHEMA_REGISTRY_URL_CONFIG, MOCK_SCHEMA_REGISTRY_URL), false);
        inputTopic = testDriver.createInputTopic(INPUT_TOPIC, new StringSerializer(), userSerde.serializer());
        outputTopic = testDriver.createOutputTopic(OUTPUT_TOPIC, new StringDeserializer(), userSerde.deserializer());
        userTable = testDriver.getKeyValueStore(USER_TABLE);
    }

    @AfterEach
    void tearDown() {
        testDriver.close();
    }

    @Test
    void forwards_records_to_output_topic() {
        var user = new User("John", 33, "blue");

        inputTopic.pipeInput("234", user);

        var outputRecord = outputTopic.readKeyValue();
        assertThat(outputRecord.key).isEqualTo("234");
        assertThat(outputRecord.value).isEqualTo(user);
    }

    @Test
    void materializes_latest_value_per_key_in_state_store() {
        inputTopic.pipeInput("john", new User("John", 33, "blue"));
        inputTopic.pipeInput("jane", new User("Jane", 7, null));
        inputTopic.pipeInput("john", new User("John", 34, "red"));

        try (var all = userTable.all()) {
            assertThat(all).toIterable().hasSize(2);
        }
        assertThat(userTable.get("john")).isEqualTo(new User("John", 34, "red"));
        assertThat(userTable.get("jane")).isEqualTo(new User("Jane", 7, null));
    }

    @Test
    void tombstone_deletes_key_from_state_store() {
        inputTopic.pipeInput("john", new User("John", 33, "blue"));

        inputTopic.pipeInput("john", (User) null);

        assertThat(userTable.get("john")).isNull();
    }
}
