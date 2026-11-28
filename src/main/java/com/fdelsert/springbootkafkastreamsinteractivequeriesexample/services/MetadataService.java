package com.fdelsert.springbootkafkastreamsinteractivequeriesexample.services;

import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import org.apache.kafka.common.serialization.Serializer;
import org.apache.kafka.streams.KafkaStreams;
import org.apache.kafka.streams.KeyQueryMetadata;
import org.apache.kafka.streams.StreamsMetadata;
import org.springframework.kafka.config.StreamsBuilderFactoryBean;
import org.springframework.stereotype.Service;

/**
 * Looks up StreamsMetadata from KafkaStreams and converts the results into records that can be JSON
 * serialized.
 */
@Service
public class MetadataService {

    private final StreamsBuilderFactoryBean streamsBuilderFactoryBean;

    public MetadataService(StreamsBuilderFactoryBean streamsBuilderFactoryBean) {
        this.streamsBuilderFactoryBean = streamsBuilderFactoryBean;
    }

    /**
     * Get the metadata for all of the instances of this Kafka Streams application.
     *
     * @return list of {@link HostStoreInfo}, empty if Kafka Streams hasn't been started
     */
    public Optional<List<HostStoreInfo>> streamsMetadata() {
        return kafkaStreams()
                .map(KafkaStreams::metadataForAllStreamsClients)
                .map(this::mapInstancesToHostStoreInfo);
    }

    /**
     * Get the metadata for all instances of this Kafka Streams application that currently host the
     * provided store.
     *
     * @param store the store to locate
     * @return list of {@link HostStoreInfo}, empty if Kafka Streams hasn't been started
     */
    public Optional<List<HostStoreInfo>> streamsMetadataForStore(final String store) {
        return kafkaStreams()
                .map(ks -> ks.streamsMetadataForStore(store))
                .map(this::mapInstancesToHostStoreInfo);
    }

    /**
     * Find the instance of this Kafka Streams application that hosts the active partition the given
     * key belongs to (whether or not the key exists).
     *
     * @param store the store to look in
     * @param key   the key to locate
     * @return the {@link HostStoreInfo}, empty if Kafka Streams hasn't been started or if the metadata is not
     * available (unknown store, rebalancing in progress)
     */
    public <K> Optional<HostStoreInfo> streamsMetadataForStoreAndKey(
            final String store, final K key, final Serializer<K> serializer) {
        return keyQueryMetadata(store, key, serializer)
                .map(metadata -> new HostStoreInfo(
                        metadata.activeHost().host(),
                        metadata.activeHost().port(),
                        Collections.singleton(store)));
    }

    /**
     * Raw Kafka Streams metadata for a key: partition, active host and standby hosts.
     *
     * @return empty if Kafka Streams hasn't been started or if the metadata is not available (unknown store,
     * rebalancing in progress)
     */
    public <K> Optional<KeyQueryMetadata> keyQueryMetadata(
            final String store, final K key, final Serializer<K> serializer) {
        return kafkaStreams()
                .map(ks -> ks.queryMetadataForKey(store, key, serializer))
                .filter(metadata -> !KeyQueryMetadata.NOT_AVAILABLE.equals(metadata));
    }

    private Optional<KafkaStreams> kafkaStreams() {
        return Optional.ofNullable(streamsBuilderFactoryBean.getKafkaStreams());
    }

    private List<HostStoreInfo> mapInstancesToHostStoreInfo(
            final Collection<StreamsMetadata> metadatas) {
        return metadatas.stream()
                .map(metadata -> new HostStoreInfo(metadata.host(), metadata.port(), metadata.stateStoreNames()))
                .toList();
    }
}
