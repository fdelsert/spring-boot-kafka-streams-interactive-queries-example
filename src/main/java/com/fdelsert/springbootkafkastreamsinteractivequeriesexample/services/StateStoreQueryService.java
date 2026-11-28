package com.fdelsert.springbootkafkastreamsinteractivequeriesexample.services;

import static org.apache.kafka.streams.StoreQueryParameters.fromNameAndType;
import static org.springframework.http.HttpStatus.NOT_FOUND;
import static org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

import com.fdelsert.springbootkafkastreamsinteractivequeriesexample.avro.AvroJsonConverter;
import com.fdelsert.springbootkafkastreamsinteractivequeriesexample.controller.KeyValueRecord;
import org.apache.avro.generic.GenericRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.apache.kafka.streams.KafkaStreams;
import org.apache.kafka.streams.KeyValue;
import org.apache.kafka.streams.state.HostInfo;
import org.apache.kafka.streams.state.KeyValueIterator;
import org.apache.kafka.streams.state.QueryableStoreTypes;
import org.apache.kafka.streams.state.ReadOnlyKeyValueStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.kafka.config.StreamsBuilderFactoryBean;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

/**
 * Queries a key-value state store, wherever its data lives.
 * <p>
 * The store is partitioned like its input topic: each application instance only holds the partitions it is
 * assigned. A single-key lookup is therefore routed to the instance owning the key, and "all"/"range" queries
 * are fanned out to every instance hosting the store, then merged.
 */
@Service
public class StateStoreQueryService {

    private static final Duration REMOTE_TIMEOUT = Duration.ofSeconds(5);
    private static final ParameterizedTypeReference<List<KeyValueRecord>> KEY_VALUE_LIST = new ParameterizedTypeReference<>() {
    };

    private final StreamsBuilderFactoryBean streamsBuilderFactoryBean;
    private final MetadataService metadataService;
    private final HostInfo thisHost;
    private final RestClient restClient;

    public StateStoreQueryService(
            StreamsBuilderFactoryBean streamsBuilderFactoryBean,
            MetadataService metadataService,
            @Value("${spring.kafka.streams.properties.application.server}") String applicationServer) {
        this.streamsBuilderFactoryBean = streamsBuilderFactoryBean;
        this.metadataService = metadataService;
        this.thisHost = HostInfo.buildFromEndpoint(applicationServer);
        var httpClient = HttpClient.newBuilder().connectTimeout(REMOTE_TIMEOUT).build();
        var requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(REMOTE_TIMEOUT);
        this.restClient = RestClient.builder().requestFactory(requestFactory).build();
    }

    /**
     * Get a single key, from this instance or from the instance that owns it.
     */
    public KeyValueRecord byKey(String storeName, String key) {
        HostStoreInfo owner = metadataService.streamsMetadataForStoreAndKey(storeName, key, new StringSerializer())
                .orElseThrow(() -> new ResponseStatusException(SERVICE_UNAVAILABLE,
                        "Metadata not available for store '" + storeName + "' (unknown store or rebalancing in progress)."));

        if (!isThisHost(owner)) {
            return restClient.get()
                    .uri("http://{host}:{port}/state/keyvalue/{store}/{key}", owner.host(), owner.port(), storeName, key)
                    .retrieve()
                    .body(KeyValueRecord.class);
        }

        GenericRecord value = localStore(storeName).get(key);
        if (value == null) {
            throw new ResponseStatusException(NOT_FOUND, "Key '" + key + "' not found.");
        }
        return new KeyValueRecord(key, AvroJsonConverter.toJsonValue(value));
    }

    /**
     * Get all the key-values of the store.
     *
     * @param localOnly {@code true} to only return the data held by this instance
     */
    public List<KeyValueRecord> all(String storeName, boolean localOnly) {
        if (localOnly) {
            return queryLocal(storeName, ReadOnlyKeyValueStore::all);
        }
        return fanOut(storeName, host -> restClient.get()
                .uri("http://{host}:{port}/state/keyvalues/{store}/all?localOnly=true", host.host(), host.port(), storeName)
                .retrieve()
                .body(KEY_VALUE_LIST),
                () -> queryLocal(storeName, ReadOnlyKeyValueStore::all));
    }

    /**
     * Get the key-values whose key is within [from, to].
     *
     * @param localOnly {@code true} to only return the data held by this instance
     */
    public List<KeyValueRecord> range(String storeName, String from, String to, boolean localOnly) {
        if (localOnly) {
            return queryLocal(storeName, store -> store.range(from, to));
        }
        return fanOut(storeName, host -> restClient.get()
                .uri("http://{host}:{port}/state/keyvalues/{store}/range/{from}/{to}?localOnly=true",
                        host.host(), host.port(), storeName, from, to)
                .retrieve()
                .body(KEY_VALUE_LIST),
                () -> queryLocal(storeName, store -> store.range(from, to)));
    }

    /**
     * Queries every instance hosting the store (locally for this one, over HTTP for the others) and merges the
     * results, sorted by key. Any remote failure fails the whole request rather than returning partial data.
     */
    private List<KeyValueRecord> fanOut(
            String storeName,
            Function<HostStoreInfo, List<KeyValueRecord>> remoteQuery,
            Supplier<List<KeyValueRecord>> localQuery) {
        List<HostStoreInfo> hosts = metadataService.streamsMetadataForStore(storeName)
                .filter(list -> !list.isEmpty())
                .orElseThrow(() -> new ResponseStatusException(SERVICE_UNAVAILABLE,
                        "No instance currently hosts store '" + storeName + "' (unknown store or rebalancing in progress)."));

        List<KeyValueRecord> results = new ArrayList<>();
        for (HostStoreInfo host : hosts) {
            List<KeyValueRecord> hostResults = isThisHost(host) ? localQuery.get() : remoteQuery.apply(host);
            if (hostResults != null) {
                results.addAll(hostResults);
            }
        }
        results.sort(Comparator.comparing(KeyValueRecord::key));
        return results;
    }

    private List<KeyValueRecord> queryLocal(
            String storeName,
            Function<ReadOnlyKeyValueStore<String, GenericRecord>, KeyValueIterator<String, GenericRecord>> query) {
        List<KeyValueRecord> results = new ArrayList<>();
        try (KeyValueIterator<String, GenericRecord> iterator = query.apply(localStore(storeName))) {
            while (iterator.hasNext()) {
                KeyValue<String, GenericRecord> next = iterator.next();
                results.add(new KeyValueRecord(next.key, AvroJsonConverter.toJsonValue(next.value)));
            }
        }
        return results;
    }

    /**
     * The local view of the store. Throws {@link org.apache.kafka.streams.errors.InvalidStateStoreException}
     * (mapped to an HTTP error) if the store is unknown or not queryable yet, e.g. during a rebalance.
     */
    private ReadOnlyKeyValueStore<String, GenericRecord> localStore(String storeName) {
        return kafkaStreams().store(fromNameAndType(storeName, QueryableStoreTypes.keyValueStore()));
    }

    private KafkaStreams kafkaStreams() {
        return Optional.ofNullable(streamsBuilderFactoryBean.getKafkaStreams())
                .orElseThrow(() -> new ResponseStatusException(SERVICE_UNAVAILABLE, "Kafka Streams hasn't been started."));
    }

    private boolean isThisHost(HostStoreInfo host) {
        return thisHost.equals(new HostInfo(host.host(), host.port()));
    }
}
