package com.portablecreator.stratumchroma.golden;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.module.SimpleModule;

import java.io.IOException;
import java.util.function.Function;

/**
 * The golden encoding (scripts/golden-rec.ts, tag v0.4.0) onto the port's types: a typed array {$t, b64} is a
 * Java primitive array and back; everything else is Jackson's own record and List mapping.
 */
public final class Codec {
    public static final ObjectMapper MAPPER = new ObjectMapper()
            // Off: TypeScript's types are structural, so an argument may carry more fields than the record
            // (a grid passed as a whole result). A field the port drops still fails, in the result's keys.
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .registerModule(new SimpleModule("golden")
                    .addDeserializer(byte[].class, typed(Golden::u8))
                    .addDeserializer(int[].class, typed(Golden::i32))
                    .addDeserializer(float[].class, typed(Golden::f32))
                    .addDeserializer(double[].class, typed(Golden::f64))
                    .addSerializer(byte[].class, writer(a -> Golden.u8("Uint8Array", a)))
                    .addSerializer(int[].class, writer(a -> Golden.i32("Int32Array", a)))
                    .addSerializer(float[].class, writer(Golden::f32))
                    .addSerializer(double[].class, writer(Golden::f64)));

    private Codec() {}

    public static <T> T read(JsonNode n, Class<T> type) {
        try {
            return MAPPER.treeToValue(defined(n), type);
        } catch (IOException e) {
            throw new IllegalArgumentException("golden value is not a " + type.getSimpleName() + ": " + e.getMessage(), e);
        }
    }

    public static <T> java.util.List<T> list(JsonNode n, Class<T> type) {
        return MAPPER.convertValue(defined(n), MAPPER.getTypeFactory().constructCollectionType(java.util.List.class, type));
    }

    /** An argument that may be absent, null or undefined ({$n: "undefined"}): null for all three. */
    public static JsonNode opt(java.util.List<JsonNode> args, int i) {
        if (i >= args.size()) return null;
        JsonNode n = args.get(i);
        return n == null || n.isNull() || (n.isObject() && "undefined".equals(n.path("$n").asText(null))) ? null : n;
    }

    static boolean isUndefined(JsonNode n) {
        return n != null && n.isObject() && n.size() == 1 && "undefined".equals(n.path("$n").asText(null));
    }

    /** A copy with each {$n: "undefined"} as null: a record has no "explicitly undefined" (TypeScript's {...e, base: undefined}). */
    static JsonNode defined(JsonNode n) {
        if (isUndefined(n)) return com.fasterxml.jackson.databind.node.NullNode.getInstance();
        if (n.isObject() && !Golden.isTyped(n)) {
            com.fasterxml.jackson.databind.node.ObjectNode o = Golden.JSON.createObjectNode();
            n.properties().forEach(e -> o.set(e.getKey(), defined(e.getValue())));
            return o;
        }
        if (n.isArray()) {
            com.fasterxml.jackson.databind.node.ArrayNode a = Golden.JSON.createArrayNode();
            n.forEach(x -> a.add(defined(x)));
            return a;
        }
        return n;
    }

    /**
     * The fields a record type has that this value lacks, at any depth (lists of records included):
     * a TypeScript-only input, such as verify's hand-made old files, that a Java record cannot hold.
     */
    public static java.util.List<String> missing(JsonNode n, Class<?> type) {
        java.util.List<String> out = new java.util.ArrayList<>();
        missing(n, type, "", out);
        return out;
    }

    private static void missing(JsonNode n, java.lang.reflect.Type type, String path, java.util.List<String> out) {
        if (n == null || n.isNull()) return;
        if (type instanceof java.lang.reflect.ParameterizedType pt && pt.getRawType() == java.util.List.class && n.isArray()) {
            int i = 0;
            for (JsonNode x : n) missing(x, pt.getActualTypeArguments()[0], path + "[" + i++ + "]", out);
            return;
        }
        if (!(type instanceof Class<?> c) || !c.isRecord() || !n.isObject()) return;
        for (java.lang.reflect.RecordComponent rc : c.getRecordComponents()) {
            boolean optional = rc.getAccessor().getAnnotation(com.fasterxml.jackson.annotation.JsonInclude.class) != null; // JsonInclude cannot target a record component: Java puts it on the accessor
            if (!n.has(rc.getName())) { if (!optional) out.add(path + "." + rc.getName()); }
            else missing(n.get(rc.getName()), rc.getGenericType(), path + "." + rc.getName(), out);
        }
    }

    public static JsonNode write(Object v) {
        return MAPPER.valueToTree(v);
    }

    private static <T> JsonDeserializer<T> typed(Function<JsonNode, T> decode) {
        return new JsonDeserializer<>() {
            @Override public T deserialize(JsonParser p, DeserializationContext ctxt) throws IOException {
                JsonNode n = p.readValueAsTree();
                if (!Golden.isTyped(n)) throw ctxt.weirdStringException(String.valueOf(n), Object.class, "expected a typed array {$t, b64}");
                return decode.apply(n);
            }
        };
    }

    private static <T> JsonSerializer<T> writer(Function<T, JsonNode> encode) {
        return new JsonSerializer<>() {
            @Override public void serialize(T value, JsonGenerator gen, SerializerProvider serializers) throws IOException {
                gen.writeTree(encode.apply(value));
            }
        };
    }
}
