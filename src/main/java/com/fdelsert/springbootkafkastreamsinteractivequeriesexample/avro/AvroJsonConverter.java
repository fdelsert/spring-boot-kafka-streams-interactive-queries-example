package com.fdelsert.springbootkafkastreamsinteractivequeriesexample.avro;

import java.nio.ByteBuffer;
import java.util.Base64;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;

import org.apache.avro.Schema;
import org.apache.avro.generic.GenericEnumSymbol;
import org.apache.avro.generic.GenericFixed;
import org.apache.avro.generic.GenericRecord;

/**
 * Converts Avro values (generic or specific records) into plain Java structures
 * ({@link Map}, {@link java.util.List}, {@link String}, numbers...) that Jackson serializes as natural JSON,
 * i.e. without Avro's union type wrappers such as {@code {"int": 42}}.
 */
public final class AvroJsonConverter {

    private AvroJsonConverter() {
    }

    public static Object toJsonValue(Object value) {
        return switch (value) {
            case null -> null;
            case GenericRecord avroRecord -> recordToMap(avroRecord);
            case CharSequence chars -> chars.toString();
            case GenericEnumSymbol<?> symbol -> symbol.toString();
            case GenericFixed fixed -> Base64.getEncoder().encodeToString(fixed.bytes());
            case ByteBuffer buffer -> Base64.getEncoder().encodeToString(toBytes(buffer));
            case Map<?, ?> map -> mapToMap(map);
            case Collection<?> collection -> collection.stream().map(AvroJsonConverter::toJsonValue).toList();
            default -> value; // numbers, booleans, java.time logical types...
        };
    }

    private static Map<String, Object> recordToMap(GenericRecord avroRecord) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (Schema.Field field : avroRecord.getSchema().getFields()) {
            result.put(field.name(), toJsonValue(avroRecord.get(field.pos())));
        }
        return result;
    }

    private static Map<String, Object> mapToMap(Map<?, ?> map) {
        Map<String, Object> result = new LinkedHashMap<>();
        map.forEach((k, v) -> result.put(String.valueOf(k), toJsonValue(v)));
        return result;
    }

    private static byte[] toBytes(ByteBuffer buffer) {
        ByteBuffer copy = buffer.duplicate();
        byte[] bytes = new byte[copy.remaining()];
        copy.get(bytes);
        return bytes;
    }
}
