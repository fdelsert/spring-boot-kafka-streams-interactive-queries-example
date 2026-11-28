package com.fdelsert.springbootkafkastreamsinteractivequeriesexample;

import static com.fdelsert.springbootkafkastreamsinteractivequeriesexample.config.TopicConfig.INPUT_TOPIC;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.nio.file.Files;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import example.avro.User;
import io.confluent.kafka.serializers.AbstractKafkaSchemaSerDeConfig;
import io.confluent.kafka.streams.serdes.avro.SpecificAvroSerde;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.test.util.TestSocketUtils;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.ConfluentKafkaContainer;

/**
 * The heart of the demo: two instances of the application share the state store partitions, and each of them can
 * answer any query, whichever instance actually holds the data.
 */
@Testcontainers
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class MultiInstanceIntegrationTest {

    private static final String MOCK_SCHEMA_REGISTRY_URL = "mock://multi-instance-it";
    private static final String STORE = "user-table";
    private static final Duration TIMEOUT = Duration.ofSeconds(60);
    private static final Set<String> KEYS = IntStream.range(0, 20)
            .mapToObj(i -> "user-%02d".formatted(i))
            .collect(Collectors.toSet());
    private static final ParameterizedTypeReference<List<Map<String, Object>>> JSON_LIST = new ParameterizedTypeReference<>() {
    };

    @Container
    static final ConfluentKafkaContainer kafka = new ConfluentKafkaContainer("confluentinc/cp-kafka:8.4.1");

    private static ConfigurableApplicationContext instance1;
    private static ConfigurableApplicationContext instance2;
    private static RestClient client1;
    private static RestClient client2;

    @BeforeAll
    static void startInstancesAndProduceData() throws Exception {
        int port1 = TestSocketUtils.findAvailableTcpPort();
        int port2 = TestSocketUtils.findAvailableTcpPort();
        instance1 = startInstance(port1);
        instance2 = startInstance(port2);
        client1 = RestClient.create("http://localhost:" + port1);
        client2 = RestClient.create("http://localhost:" + port2);

        // wait for both instances to have joined the group, before producing data
        await().atMost(TIMEOUT).ignoreExceptions().untilAsserted(() ->
                assertThat(client1.get().uri("/state/instances/{store}", STORE).retrieve().body(JSON_LIST)).hasSize(2));

        try (var producer = createProducer()) {
            for (String key : KEYS) {
                producer.send(new ProducerRecord<>(INPUT_TOPIC, key, new User("name-" + key, 1, "blue"))).get();
            }
        }
    }

    @AfterAll
    static void stopInstances() {
        if (instance1 != null) {
            instance1.close();
        }
        if (instance2 != null) {
            instance2.close();
        }
    }

    @Test
    void state_store_is_split_between_instances() {
        await().atMost(TIMEOUT).ignoreExceptions().untilAsserted(() -> {
            Set<String> local1 = keys(client1, "/state/keyvalues/{store}/all?localOnly=true");
            Set<String> local2 = keys(client2, "/state/keyvalues/{store}/all?localOnly=true");

            assertThat(local1).isNotEmpty().doesNotContainAnyElementsOf(local2);
            assertThat(local2).isNotEmpty();
            assertThat(union(local1, local2)).isEqualTo(KEYS);
        });
    }

    @Test
    void every_key_can_be_read_from_every_instance() {
        await().atMost(TIMEOUT).ignoreExceptions().untilAsserted(() -> {
            for (String key : KEYS) {
                for (RestClient client : List.of(client1, client2)) {
                    Map<String, Object> keyValue = client.get()
                            .uri("/state/keyvalue/{store}/{key}", STORE, key)
                            .retrieve()
                            .body(new ParameterizedTypeReference<>() {
                            });
                    assertThat(keyValue).containsEntry("key", key);
                    assertThat(keyValue.get("value")).isEqualTo(Map.of("name", "name-" + key, "favorite_number", 1, "favorite_color", "blue"));
                }
            }
        });
    }

    @Test
    void all_query_merges_every_instance_sorted_by_key() {
        List<String> expected = KEYS.stream().sorted().toList();

        await().atMost(TIMEOUT).ignoreExceptions().untilAsserted(() -> {
            for (RestClient client : List.of(client1, client2)) {
                List<String> keys = client.get().uri("/state/keyvalues/{store}/all", STORE).retrieve().body(JSON_LIST)
                        .stream().map(keyValue -> (String) keyValue.get("key")).toList();
                assertThat(keys).isEqualTo(expected);
            }
        });
    }

    /**
     * Instance 2 becomes unreachable (think of a pod being restarted) but is still a member of the group: it remains
     * the owner of its partitions, no rebalance happens. Its keys are still served by instance 1, from the standby
     * copy it keeps of those partitions.
     * <p>
     * Runs last: instance 2 can't be queried afterwards.
     */
    @Test
    @Order(Integer.MAX_VALUE)
    void keys_of_an_unreachable_instance_are_served_from_standby_copy() {
        Set<String> keysOfInstance2 = keys(client2, "/state/keyvalues/{store}/all?localOnly=true");
        assertThat(keysOfInstance2).isNotEmpty();
        // the standby copy on instance 1 is up to date
        await().atMost(TIMEOUT).ignoreExceptions().untilAsserted(() -> keysOfInstance2.forEach(key ->
                assertThat(client1.get().uri("/state/keyvalue/{store}/{key}?localOnly=true", STORE, key)
                        .retrieve().toBodilessEntity().getStatusCode().is2xxSuccessful()).isTrue()));

        // only the HTTP server stops: Kafka Streams keeps running on instance 2
        ((WebServerApplicationContext) instance2).getWebServer().stop();

        for (String key : keysOfInstance2) {
            Map<String, Object> keyValue = client1.get()
                    .uri("/state/keyvalue/{store}/{key}", STORE, key)
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {
                    });
            assertThat(keyValue).containsEntry("key", key);
        }
        // "all" needs the active copy of every partition: not available until instance 2 is back (or evicted)
        assertThatThrownBy(() -> client1.get().uri("/state/keyvalues/{store}/all", STORE).retrieve().toBodilessEntity())
                .isInstanceOfSatisfying(HttpServerErrorException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(502));
    }

    private static ConfigurableApplicationContext startInstance(int port) throws Exception {
        return new SpringApplicationBuilder(SpringBootKafkaStreamsInteractiveQueriesExampleApplication.class).run(
                "--server.port=" + port,
                "--spring.kafka.bootstrap-servers=" + kafka.getBootstrapServers(),
                "--spring.kafka.streams.application-id=multi-instance-it",
                "--spring.kafka.streams.properties.application.server=localhost:" + port,
                "--spring.kafka.streams.properties.schema.registry.url=" + MOCK_SCHEMA_REGISTRY_URL,
                // standby copies are fed by the changelog, written at each commit (every 30 s by default)
                "--spring.kafka.streams.properties.commit.interval.ms=1000",
                "--spring.kafka.streams.state-dir=" + Files.createTempDirectory("kafka-streams-it-"));
    }

    private static KafkaProducer<String, User> createProducer() {
        var serde = new SpecificAvroSerde<User>();
        serde.configure(Map.of(AbstractKafkaSchemaSerDeConfig.SCHEMA_REGISTRY_URL_CONFIG, MOCK_SCHEMA_REGISTRY_URL), false);
        Map<String, Object> props = Map.of(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers());
        return new KafkaProducer<>(props, new StringSerializer(), serde.serializer());
    }

    private static Set<String> keys(RestClient client, String uri) {
        return client.get().uri(uri, STORE).retrieve().body(JSON_LIST).stream()
                .map(keyValue -> (String) keyValue.get("key"))
                .collect(Collectors.toSet());
    }

    private static Set<String> union(Set<String> a, Set<String> b) {
        return Stream.concat(a.stream(), b.stream()).collect(Collectors.toSet());
    }
}
