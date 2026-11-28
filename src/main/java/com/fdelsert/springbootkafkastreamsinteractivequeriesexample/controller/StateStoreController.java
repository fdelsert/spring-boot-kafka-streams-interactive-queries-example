package com.fdelsert.springbootkafkastreamsinteractivequeriesexample.controller;

import static org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE;

import java.util.List;

import com.fdelsert.springbootkafkastreamsinteractivequeriesexample.services.HostStoreInfo;
import com.fdelsert.springbootkafkastreamsinteractivequeriesexample.services.MetadataService;
import com.fdelsert.springbootkafkastreamsinteractivequeriesexample.services.StateStoreQueryService;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * REST API exposing the Kafka Streams state stores (Interactive Queries) and the metadata describing which
 * instance hosts which part of them.
 */
@RestController
@RequestMapping("/state")
public class StateStoreController {

    private static final String NOT_STARTED = "Kafka Streams hasn't been started.";

    private final StateStoreQueryService queryService;
    private final MetadataService metadataService;

    public StateStoreController(StateStoreQueryService queryService, MetadataService metadataService) {
        this.queryService = queryService;
        this.metadataService = metadataService;
    }

    /**
     * Get a key-value pair from a key-value store, whichever instance holds it.
     *
     * @param localOnly answer from the copy (active or standby) held by the instance receiving the request
     */
    @GetMapping("/keyvalue/{storeName}/{key}")
    public KeyValueRecord byKey(
            @PathVariable String storeName,
            @PathVariable String key,
            @RequestParam(defaultValue = "false") boolean localOnly) {
        return queryService.byKey(storeName, key, localOnly);
    }

    /**
     * Get all the key-value pairs of a store, gathered from every instance (sorted by key).
     *
     * @param localOnly only return the data held by the instance receiving the request
     */
    @GetMapping("/keyvalues/{storeName}/all")
    public List<KeyValueRecord> allForStore(
            @PathVariable String storeName,
            @RequestParam(defaultValue = "false") boolean localOnly) {
        return queryService.all(storeName, localOnly);
    }

    /**
     * Get the key-value pairs whose key is within the range from...to (inclusive), gathered from every instance
     * (sorted by key).
     *
     * @param localOnly only return the data held by the instance receiving the request
     */
    @GetMapping("/keyvalues/{storeName}/range/{from}/{to}")
    public List<KeyValueRecord> keyRangeForStore(
            @PathVariable String storeName,
            @PathVariable String from,
            @PathVariable String to,
            @RequestParam(defaultValue = "false") boolean localOnly) {
        return queryService.range(storeName, from, to, localOnly);
    }

    /**
     * Get the metadata of all the instances of this Kafka Streams application.
     */
    @GetMapping("/instances")
    public List<HostStoreInfo> streamsMetadata() {
        return metadataService.streamsMetadata()
                .orElseThrow(() -> new ResponseStatusException(SERVICE_UNAVAILABLE, NOT_STARTED));
    }

    /**
     * Get the metadata of the instances currently hosting the given store.
     */
    @GetMapping("/instances/{storeName}")
    public List<HostStoreInfo> streamsMetadataForStore(@PathVariable String storeName) {
        return metadataService.streamsMetadataForStore(storeName)
                .orElseThrow(() -> new ResponseStatusException(SERVICE_UNAVAILABLE, NOT_STARTED));
    }

    /**
     * Find the instance that hosts (or would host) the given key of the given store.
     */
    @GetMapping("/instance/{storeName}/{key}")
    public HostStoreInfo streamsMetadataForStoreAndKey(@PathVariable String storeName, @PathVariable String key) {
        return metadataService.streamsMetadataForStoreAndKey(storeName, key, new StringSerializer())
                .orElseThrow(() -> new ResponseStatusException(SERVICE_UNAVAILABLE,
                        "Metadata not available for store '" + storeName + "' (unknown store or rebalancing in progress)."));
    }
}
