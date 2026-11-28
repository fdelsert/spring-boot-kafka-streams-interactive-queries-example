package com.fdelsert.springbootkafkastreamsinteractivequeriesexample.controller;

import org.apache.kafka.streams.errors.InvalidStateStoreException;
import org.apache.kafka.streams.errors.UnknownStateStoreException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * Maps Kafka Streams and inter-instance call failures to meaningful HTTP responses (RFC 9457 problem details).
 */
@RestControllerAdvice
public class StateStoreExceptionHandler {

    /** The store name doesn't exist in the topology. */
    @ExceptionHandler(UnknownStateStoreException.class)
    ProblemDetail unknownStore(UnknownStateStoreException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.getMessage());
    }

    /** The store exists but can't be queried right now: application starting, rebalancing, migrating... */
    @ExceptionHandler(InvalidStateStoreException.class)
    ProblemDetail storeNotQueryable(InvalidStateStoreException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
    }

    /** The instance we forwarded the query to answered with an error: relay its status (e.g. 404 key not found). */
    @ExceptionHandler(RestClientResponseException.class)
    ProblemDetail remoteError(RestClientResponseException e) {
        ProblemDetail remote = e.getResponseBodyAs(ProblemDetail.class);
        String detail = remote != null && remote.getDetail() != null ? remote.getDetail() : e.getStatusText();
        return ProblemDetail.forStatusAndDetail(e.getStatusCode(), detail);
    }

    /** The instance we forwarded the query to couldn't be reached. */
    @ExceptionHandler(RestClientException.class)
    ProblemDetail remoteUnreachable(RestClientException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_GATEWAY, "Remote instance unreachable: " + e.getMessage());
    }
}
