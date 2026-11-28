package com.fdelsert.springbootkafkastreamsinteractivequeriesexample.processor;

import static com.fdelsert.springbootkafkastreamsinteractivequeriesexample.config.TopicConfig.INPUT_TOPIC;
import static com.fdelsert.springbootkafkastreamsinteractivequeriesexample.config.TopicConfig.OUTPUT_TOPIC;
import static com.fdelsert.springbootkafkastreamsinteractivequeriesexample.processor.StreamProcessor.USER_TABLE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.fdelsert.springbootkafkastreamsinteractivequeriesexample.TestcontainersConfiguration;
import example.avro.User;
import io.confluent.kafka.serializers.AbstractKafkaSchemaSerDeConfig;
import io.confluent.kafka.streams.serdes.avro.SpecificAvroSerde;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.kafka.autoconfigure.KafkaConnectionDetails;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;

/**
 * End-to-end test: real Kafka broker (Testcontainers), mock schema registry, REST API through MockMvc.
 */
@SpringBootTest(properties = {
        "spring.kafka.streams.properties.schema.registry.url=" + StreamProcessorIntegrationTest.MOCK_SCHEMA_REGISTRY_URL,
        // fresh local state for each run: the broker (Testcontainers) is new each time too
        "spring.kafka.streams.state-dir=${java.io.tmpdir}/kafka-streams-it-${random.uuid}"
})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class StreamProcessorIntegrationTest {

    static final String MOCK_SCHEMA_REGISTRY_URL = "mock://integration-test";
    private static final Duration TIMEOUT = Duration.ofSeconds(60);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private KafkaConnectionDetails kafkaConnectionDetails;

    private Producer<String, User> producer;

    @BeforeAll
    void createProducer() {
        Map<String, Object> producerProps = KafkaTestUtils.producerProps(bootstrapServers());
        producerProps.put(AbstractKafkaSchemaSerDeConfig.SCHEMA_REGISTRY_URL_CONFIG, MOCK_SCHEMA_REGISTRY_URL);
        producer = new DefaultKafkaProducerFactory<>(producerProps, new StringSerializer(), userSerde().serializer())
                .createProducer();
    }

    @AfterAll
    void closeProducer() {
        producer.close();
    }

    @Test
    void forwards_records_to_output_topic() throws Exception {
        var user = new User("John", 33, "blue");

        produce("output-john", user);

        try (Consumer<String, User> consumer = createConsumer()) {
            Map<String, User> received = new HashMap<>();
            await().atMost(TIMEOUT).untilAsserted(() -> {
                consumer.poll(Duration.ofMillis(500)).forEach(rec -> received.put(rec.key(), rec.value()));
                assertThat(received).containsEntry("output-john", user);
            });
        }
    }

    @Test
    void queries_key_from_state_store() throws Exception {
        produce("key-john", new User("John", 33, "blue"));

        awaitKey("key-john");

        mockMvc.perform(get("/state/keyvalue/{store}/{key}", USER_TABLE, "key-john"))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"key": "key-john", "value": {"name": "John", "favorite_number": 33, "favorite_color": "blue"}}
                        """, JsonCompareMode.STRICT));
    }

    @Test
    void queries_all_and_range_sorted_by_key() throws Exception {
        produce("range-c", new User("Charlie", null, "green"));
        produce("range-a", new User("Alice", 42, "blue"));
        produce("range-b", new User("Bob", 7, null));
        produce("range-z", new User("Zoe", 1, "red"));

        List.of("range-a", "range-b", "range-c", "range-z").forEach(this::awaitKey);

        mockMvc.perform(get("/state/keyvalues/{store}/all", USER_TABLE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].key", hasItems("range-a", "range-b", "range-c", "range-z")));

        mockMvc.perform(get("/state/keyvalues/{store}/range/{from}/{to}", USER_TABLE, "range-a", "range-c"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].key", contains("range-a", "range-b", "range-c")))
                .andExpect(jsonPath("$[2].value.favorite_number").value(nullValue()));
    }

    @Test
    void missing_key_returns_404() throws Exception {
        awaitStoreQueryable();

        mockMvc.perform(get("/state/keyvalue/{store}/{key}", USER_TABLE, "does-not-exist"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Key 'does-not-exist' not found."));
    }

    @Test
    void exposes_instances_metadata() throws Exception {
        awaitStoreQueryable();

        mockMvc.perform(get("/state/instances"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].host").value("localhost"))
                .andExpect(jsonPath("$[0].port").value(8080))
                .andExpect(jsonPath("$[0].storeNames", contains(USER_TABLE)));
    }

    @Test
    void health_reports_kafka_streams_state() throws Exception {
        awaitStoreQueryable();

        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.components.kafkaStream.status").value("UP"))
                .andExpect(jsonPath("$.components.kafkaStream.details.state").value("RUNNING"));
    }

    private void produce(String key, User user) throws Exception {
        producer.send(new ProducerRecord<>(INPUT_TOPIC, key, user)).get();
    }

    private void awaitKey(String key) {
        await().atMost(TIMEOUT).untilAsserted(() ->
                mockMvc.perform(get("/state/keyvalue/{store}/{key}", USER_TABLE, key)).andExpect(status().isOk()));
    }

    private void awaitStoreQueryable() {
        await().atMost(TIMEOUT).untilAsserted(() ->
                mockMvc.perform(get("/state/keyvalues/{store}/all", USER_TABLE)).andExpect(status().isOk()));
    }

    private Consumer<String, User> createConsumer() {
        Map<String, Object> consumerProps = KafkaTestUtils.consumerProps(bootstrapServers(), UUID.randomUUID().toString());
        consumerProps.put(AbstractKafkaSchemaSerDeConfig.SCHEMA_REGISTRY_URL_CONFIG, MOCK_SCHEMA_REGISTRY_URL);
        Consumer<String, User> consumer = new DefaultKafkaConsumerFactory<>(
                consumerProps, new StringDeserializer(), userSerde().deserializer()).createConsumer();
        consumer.subscribe(List.of(OUTPUT_TOPIC));
        return consumer;
    }

    private String bootstrapServers() {
        return String.join(",", kafkaConnectionDetails.getBootstrapServers());
    }

    private static SpecificAvroSerde<User> userSerde() {
        var serde = new SpecificAvroSerde<User>();
        serde.configure(Map.of(AbstractKafkaSchemaSerDeConfig.SCHEMA_REGISTRY_URL_CONFIG, MOCK_SCHEMA_REGISTRY_URL), false);
        return serde;
    }
}
