package com.fdelsert.springbootkafkastreamsinteractivequeriesexample.avro;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import example.avro.User;
import org.apache.avro.Schema;
import org.apache.avro.SchemaBuilder;
import org.apache.avro.generic.GenericData;
import org.apache.avro.util.Utf8;
import org.junit.jupiter.api.Test;

class AvroJsonConverterTest {

    @Test
    void converts_specific_record_without_union_wrappers() {
        var user = new User("Charlie", null, "green");

        Map<String, Object> expected = new HashMap<>();
        expected.put("name", "Charlie");
        expected.put("favorite_number", null);
        expected.put("favorite_color", "green");

        assertThat(AvroJsonConverter.toJsonValue(user)).isEqualTo(expected);
    }

    @Test
    void converts_nested_generic_record() {
        Schema address = SchemaBuilder.record("Address").fields().requiredString("city").endRecord();
        Schema person = SchemaBuilder.record("Person").fields()
                .name("address").type(address).noDefault()
                .name("tags").type().array().items().stringType().noDefault()
                .endRecord();

        var addressRecord = new GenericData.Record(address);
        addressRecord.put("city", new Utf8("Lyon"));
        var personRecord = new GenericData.Record(person);
        personRecord.put("address", addressRecord);
        personRecord.put("tags", List.of(new Utf8("a"), new Utf8("b")));

        assertThat(AvroJsonConverter.toJsonValue(personRecord))
                .isEqualTo(Map.of("address", Map.of("city", "Lyon"), "tags", List.of("a", "b")));
    }
}
