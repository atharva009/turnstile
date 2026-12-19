package io.github.atharva009.turnstile.ingest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * The fields of a verified Stripe event that ingest reads: id, type, created,
 * api_version, livemode and data.object. {@code rawJson} is the body exactly as
 * received, stored as the payload.
 */
public record StripeEvent(String id, String type, long created, String apiVersion, boolean livemode,
                          JsonNode dataObject, String rawJson) {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** Thrown when a verified body is not a usable event (not JSON, or a required field is missing). */
    public static final class MalformedEventException extends Exception {
        public MalformedEventException(String message) {
            super(message);
        }
    }

    public static StripeEvent parse(byte[] rawBody) throws MalformedEventException {
        String raw = new String(rawBody, StandardCharsets.UTF_8);
        JsonNode root;
        try {
            root = MAPPER.readTree(raw);
        } catch (IOException e) {
            throw new MalformedEventException("body is not JSON");
        }
        if (root == null || !root.isObject()) {
            throw new MalformedEventException("body is not a JSON object");
        }
        JsonNode id = root.get("id");
        JsonNode type = root.get("type");
        JsonNode created = root.get("created");
        JsonNode livemode = root.get("livemode");
        if (id == null || !id.isTextual() || type == null || !type.isTextual()
                || created == null || !created.canConvertToLong() || livemode == null || !livemode.isBoolean()) {
            throw new MalformedEventException("missing id, type, created or livemode");
        }
        JsonNode apiVersion = root.get("api_version");
        JsonNode dataObject = root.path("data").path("object");
        return new StripeEvent(id.asText(), type.asText(), created.asLong(),
                apiVersion == null || apiVersion.isNull() ? null : apiVersion.asText(),
                livemode.asBoolean(), dataObject.isMissingNode() ? null : dataObject, raw);
    }
}
