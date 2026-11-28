package com.fdelsert.kafkastreams.iq.services;

import java.util.Set;

public record HostStoreInfo(String host, int port, Set<String> storeNames) {}
