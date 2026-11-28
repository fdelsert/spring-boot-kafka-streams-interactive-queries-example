# Spring Boot Kafka Streams Interactive Queries Example

[![Build](https://github.com/fdelsert/spring-boot-kafka-streams-interactive-queries-example/actions/workflows/build.yml/badge.svg)](https://github.com/fdelsert/spring-boot-kafka-streams-interactive-queries-example/actions/workflows/build.yml)
![Java 25](https://img.shields.io/badge/Java-25-blue)
![Spring Boot 4.2](https://img.shields.io/badge/Spring%20Boot-4.2-brightgreen)
[![License](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](LICENSE)

This project shows how to use **Kafka Streams Interactive Queries** in a **Spring Boot** application: the state of a
Kafka Streams application is queried directly through a REST API, even when that state is **partitioned across
several application instances**.

> **This project is a learning example and is not intended for production use.** It lacks security, resilience and
> other aspects required for a production deployment.

## Technologies

- Java 25
- [Spring Boot 4](https://spring.io/projects/spring-boot)
- [Spring for Apache Kafka](https://spring.io/projects/spring-kafka): [Apache Kafka Streams Support](https://docs.spring.io/spring-kafka/reference/streams.html)
- [Apache Kafka Streams](https://kafka.apache.org/documentation/streams/) and its [Interactive Queries](https://kafka.apache.org/documentation/streams/developer-guide/interactive-queries.html)
- [Confluent Avro SerDe](https://docs.confluent.io/platform/current/schema-registry/fundamentals/serdes-develop/serdes-avro.html) with the [Karapace](https://github.com/Aiven-Open/karapace) schema registry
- [Testcontainers](https://testcontainers.com/) for the integration tests

Inspired by [WordCountInteractiveQueriesExample.java](https://github.com/confluentinc/kafka-streams-examples/blob/7.5.2-post/src/main/java/io/confluent/examples/streams/interactivequeries/WordCountInteractiveQueriesExample.java) from [Confluent's Kafka Streams Examples](https://github.com/confluentinc/kafka-streams-examples).

## How it works

The Kafka Streams topology:

1. **consumes** Avro `User` records from `input-topic` (3 partitions),
2. **materializes** them into the `user-table` key-value state store (a KTable: latest value per key, a `null` value deletes the key),
3. **forwards** them to `output-topic` (only to check the Avro SerDe end to end).

The state store is partitioned like its input topic: **each instance only holds the partitions assigned to it**.
Each instance advertises the address of its REST API through the Kafka Streams `application.server` property, so any
instance knows who holds what and can answer any query:

- a **single key** lookup is routed to the instance that owns the key's partition,
- an **all / range** query is fanned out to every instance hosting the store, and the results are merged and sorted by key.

Each partition also has a **standby replica** on another instance (`num.standby.replicas=1`): a copy of the state
kept up to date in the background from the changelog topic. If the instance owning a key can't be reached (a pod
being restarted, for instance), the key lookup falls back to the standby copy, and the instance that eventually takes
over the partition doesn't have to rebuild its state. The standby copy can be **stale**: the active instance writes
to the changelog at each commit, so the copy lags behind by up to `commit.interval.ms` (30 s by default).

```mermaid
flowchart LR
    client([curl])
    subgraph kafka [Kafka]
        topic[(input-topic<br/>partitions 0, 1, 2)]
    end
    subgraph app1 [app-1 :8080]
        store1[(user-table<br/>partitions 0, 2)]
    end
    subgraph app2 [app-2 :8082]
        store2[(user-table<br/>partition 1)]
    end
    topic --> store1
    topic --> store2
    client -- "GET /state/keyvalue/user-table/heidi" --> app1
    app1 -- "heidi lives in partition 1:<br/>forward to app-2" --> app2
    client -- "GET /state/keyvalues/user-table/all" --> app1
    app1 -- "fan out ?localOnly=true" --> app2
```

## REST API

| Endpoint | Description |
|---|---|
| `GET /state/keyvalue/{store}/{key}` | Value of a key, fetched from whichever instance owns it |
| `GET /state/keyvalues/{store}/all` | All key-values, gathered from every instance, sorted by key |
| `GET /state/keyvalues/{store}/range/{from}/{to}` | Key-values with `from <= key <= to`, gathered from every instance, sorted by key |
| `GET /state/instances` | Metadata (host, port, stores) of every instance of the application |
| `GET /state/instances/{store}` | Instances currently hosting the store |
| `GET /state/instance/{store}/{key}` | Instance that owns (or would own) the key |
| `GET /actuator/health` | Health, including the Kafka Streams state |

Add `?localOnly=true` to get only the data held by the instance you call, without routing (this is what instances
use to query each other). For a single key, the local copy can be the active one or a standby one.

Errors are returned as [RFC 9457 problem details](https://www.rfc-editor.org/rfc/rfc9457):

| Status | When |
|---|---|
| `404 Not Found` | Unknown key or unknown store |
| `503 Service Unavailable` | The store can't be queried yet (application starting, rebalancing in progress) |
| `502 Bad Gateway` | Another instance had to be queried but couldn't be reached |

## Quick Start

### Prerequisites

- Docker with Docker Compose
- Java 25 (only to run the application outside Docker or to run the tests; the Maven wrapper is included)

### Option A: two instances in Docker (recommended)

This is the most interesting setup: the `user-table` state store is split between two instances.

```bash
# Kafka, Karapace and two instances of the application (app-1 on :8080, app-2 on :8082)
docker compose --profile app up -d --build

# Wait for every service to be up
docker compose --profile app ps
```

### Option B: one instance from your IDE / Maven

```bash
# Kafka and Karapace only
docker compose up -d

# Start the application on :8080
./mvnw spring-boot:run
```

The application is configured through environment variables:

| Variable | Default | Description |
|---|---|---|
| `KAFKA_BOOTSTRAP_SERVERS` | `localhost:9092` | Kafka brokers |
| `SCHEMA_REGISTRY_URL` | `http://localhost:8081` | Schema registry (Karapace) |
| `HOST_NAME` | `localhost` | Host name other instances use to reach this one (`application.server`) |
| `TOPIC_PARTITIONS` | `3` | Partitions of the topics created at startup |
| `NUM_STANDBY_REPLICAS` | `1` | Standby copies of each state store partition (only used when there are several instances) |

### Produce sample data

```bash
./produce-sample-data.sh
```

This produces 10 records into `input-topic` (plain string keys, Avro values) through `kafka-avro-console-producer`
(the `cp-schema-registry` image is pulled automatically):

| Key | Value |
|---|---|
| `alice` | `{ name: "Alice", favorite_number: 42, favorite_color: "blue" }` |
| `bob` | `{ name: "Bob", favorite_number: 7, favorite_color: "red" }` |
| `charlie` | `{ name: "Charlie", favorite_number: null, favorite_color: "green" }` |
| `david` | `{ name: "David", favorite_number: 99, favorite_color: null }` |
| `eve` | `{ name: "Eve", favorite_number: 13, favorite_color: "purple" }` |
| `frank` | `{ name: "Frank", favorite_number: 100, favorite_color: "yellow" }` |
| `grace` | `{ name: "Grace", favorite_number: 3, favorite_color: null }` |
| `heidi` | `{ name: "Heidi", favorite_number: null, favorite_color: "orange" }` |
| `ivan` | `{ name: "Ivan", favorite_number: 21, favorite_color: "black" }` |
| `olivia` | `{ name: "Olivia", favorite_number: 8, favorite_color: "white" }` |

You can also produce a single record:

```bash
echo 'peggy:{"name":"Peggy","favorite_number":{"int":5},"favorite_color":{"string":"pink"}}' | \
  docker run --rm -i --network kafka-network confluentinc/cp-schema-registry:8.4.1 \
    kafka-avro-console-producer \
      --bootstrap-server kafka:29092 \
      --topic input-topic \
      --property schema.registry.url=http://karapace-registry:8081 \
      --property value.schema="$(tr -d '\n ' < src/main/avro/User.avsc)" \
      --property parse.key=true \
      --property key.separator=: \
      --property key.serializer=org.apache.kafka.common.serialization.StringSerializer
```

### Query the state store

#### Get a key

```bash
curl -s http://localhost:8080/state/keyvalue/user-table/alice | jq
```

```json
{
  "key": "alice",
  "value": { "name": "Alice", "favorite_number": 42, "favorite_color": "blue" }
}
```

With two instances, the same request returns the same answer on `:8080` and `:8082`, wherever `alice` actually lives.

#### Get all keys

```bash
curl -s http://localhost:8080/state/keyvalues/user-table/all | jq
```

```json
[
  { "key": "alice",   "value": { "name": "Alice",   "favorite_number": 42,   "favorite_color": "blue" } },
  { "key": "bob",     "value": { "name": "Bob",     "favorite_number": 7,    "favorite_color": "red" } },
  { "key": "charlie", "value": { "name": "Charlie", "favorite_number": null, "favorite_color": "green" } },
  { "key": "david",   "value": { "name": "David",   "favorite_number": 99,   "favorite_color": null } },
  { "key": "eve",     "value": { "name": "Eve",     "favorite_number": 13,   "favorite_color": "purple" } },
  ...
]
```

#### Get a range of keys

```bash
curl -s http://localhost:8080/state/keyvalues/user-table/range/bob/david | jq '.[].key'
```

#### See how the data is split between instances

```bash
# Which instance hosts which store
curl -s http://localhost:8080/state/instances | jq

# Which instance owns a given key
curl -s http://localhost:8080/state/instance/user-table/heidi | jq

# What each instance holds locally
curl -s 'http://localhost:8080/state/keyvalues/user-table/all?localOnly=true' | jq '.[].key'
curl -s 'http://localhost:8082/state/keyvalues/user-table/all?localOnly=true' | jq '.[].key'
```

#### Failover

```bash
docker compose stop app-2
```

`app-2` is not evicted from the group right away: Kafka waits for the session timeout (45 s) in case it comes back,
as a restarted pod would. Meanwhile:

- key lookups keep working: `heidi` (held by `app-2`) is served from the standby copy on `app-1`,
- `all` / `range` queries answer `502 Bad Gateway`: they need the active copy of every partition.

After the session timeout, `app-1` takes the partitions of `app-2` over and answers every query on its own, without
rebuilding the state thanks to its standby copies. When `app-2` comes back, it rejoins the group and a rebalance
gives it partitions again (with [static membership](#going-further), a quick restart wouldn't even trigger a
rebalance).

```bash
docker compose start app-2
```

## Tests

```bash
./mvnw verify
```

- `KafkaStreamsTest`: topology unit tests with `TopologyTestDriver` (no broker, mock schema registry).
- `StreamProcessorIntegrationTest`: end-to-end tests with a real Kafka broker started by Testcontainers
  (Docker required), a mock schema registry and the REST API called through MockMvc.
- `MultiInstanceIntegrationTest`: the heart of the demo. Two instances of the application run against the same
  broker: the test checks that the state store is split between them, that every key can be read from either
  instance, that `all` queries merge the data of both, and that the keys of an unreachable instance are still
  served from the standby copy.
- `AvroJsonConverterTest`: Avro to JSON conversion.

## Useful Commands

### Kafka

```bash
# List topics
docker exec -it kafka kafka-topics --bootstrap-server localhost:9092 --list

# Describe the input topic (partitions)
docker exec -it kafka kafka-topics --bootstrap-server localhost:9092 --describe --topic input-topic

# Consumer group of the Kafka Streams application (partition assignment per instance)
docker exec -it kafka kafka-consumer-groups --bootstrap-server localhost:9092 \
  --describe --group kafka-streams-interactive-queries-example
```

### Karapace Schema Registry

```bash
# List registered subjects
curl -s http://localhost:8081/subjects | jq

# Get the latest schema of the input topic values
curl -s http://localhost:8081/subjects/input-topic-value/versions/latest | jq
```

### Application Health

```bash
curl -s http://localhost:8080/actuator/health | jq '.components.kafkaStream'
```

## Cleanup

```bash
# Stop and remove containers (add -v to also remove persisted data)
docker compose --profile app down
```

## Going Further

Some things a production setup would typically add on top of this example:

- **static membership** (`group.instance.id` set to the pod name, e.g. in a StatefulSet) with a session timeout longer
  than a restart, plus persistent volumes for the state directory: a restarted pod comes back with its partitions and
  its state, without any rebalance;
- `all` / `range` queries served from standby copies when an instance is unreachable, and responses flagged as stale
  (with the lag reported by `KafkaStreams#allLocalStorePartitionLags`);
- security between instances, and pagination of `all` / `range` queries.

### KStreamplify

If you are looking for a production-ready solution, consider [KStreamplify](https://github.com/michelin/kstreamplify),
an open-source library by Michelin that integrates natively with Spring Boot and provides built-in support for Kafka
Streams Interactive Queries (among other features like error handling, topology testing, health checks, and more).

## License

[Apache License 2.0](LICENSE)
