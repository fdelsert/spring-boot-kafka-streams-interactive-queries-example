#!/usr/bin/env bash
#
# Produces sample User records into the input topic.
# Uses kafka-avro-console-producer from the cp-schema-registry image, attached to the docker compose network.

set -euo pipefail

TOPIC="input-topic"
NETWORK="kafka-network"
CP_VERSION="8.4.1"
SCHEMA_REGISTRY="http://karapace-registry:8081"
VALUE_SCHEMA="$(tr -d '\n ' < "$(dirname "$0")/src/main/avro/User.avsc")"

echo "🚀 Producing sample data into topic '$TOPIC'..."

docker run --rm -i \
  --network "$NETWORK" \
  "confluentinc/cp-schema-registry:$CP_VERSION" \
  kafka-avro-console-producer \
    --bootstrap-server kafka:29092 \
    --topic "$TOPIC" \
    --property schema.registry.url="$SCHEMA_REGISTRY" \
    --property value.schema="$VALUE_SCHEMA" \
    --property parse.key=true \
    --property key.separator=: \
    --property key.serializer=org.apache.kafka.common.serialization.StringSerializer << 'EOF_DATA'
alice:{"name":"Alice","favorite_number":{"int":42},"favorite_color":{"string":"blue"}}
bob:{"name":"Bob","favorite_number":{"int":7},"favorite_color":{"string":"red"}}
charlie:{"name":"Charlie","favorite_number":null,"favorite_color":{"string":"green"}}
david:{"name":"David","favorite_number":{"int":99},"favorite_color":null}
eve:{"name":"Eve","favorite_number":{"int":13},"favorite_color":{"string":"purple"}}
frank:{"name":"Frank","favorite_number":{"int":100},"favorite_color":{"string":"yellow"}}
grace:{"name":"Grace","favorite_number":{"int":3},"favorite_color":null}
heidi:{"name":"Heidi","favorite_number":null,"favorite_color":{"string":"orange"}}
ivan:{"name":"Ivan","favorite_number":{"int":21},"favorite_color":{"string":"black"}}
olivia:{"name":"Olivia","favorite_number":{"int":8},"favorite_color":{"string":"white"}}
EOF_DATA

echo "✅ Sample data produced."
echo ""
echo "You can now query the API:"
echo "  curl -s http://localhost:8080/state/keyvalue/user-table/alice | jq"
echo "  curl -s http://localhost:8080/state/keyvalues/user-table/all | jq"
echo "  curl -s http://localhost:8080/state/instances | jq"
