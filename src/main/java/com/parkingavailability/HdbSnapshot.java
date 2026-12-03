package com.parkingavailability;

import java.io.IOException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

record HdbSnapshot(Instant dataAsOf, Set<String> carParkIds, Map<String, CarAvailability> cars) {

    private static final Logger LOGGER = LoggerFactory.getLogger(HdbSnapshot.class);
    private static final ZoneId SINGAPORE = ZoneId.of("Asia/Singapore");
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    static HdbSnapshot read(byte[] payload) throws IOException {
        try {
            JsonNode items = requiredArray(JSON.readTree(payload), "items");
            HdbSnapshot latest = null;
            for (JsonNode item : items) {
                HdbSnapshot snapshot = readItem(item);
                if (latest == null || snapshot.dataAsOf().isAfter(latest.dataAsOf())) {
                    latest = snapshot;
                }
            }
            return latest;
        } catch (JacksonException | IllegalArgumentException | DateTimeParseException e) {
            throw new IOException("Invalid HDB availability payload: " + e.getMessage(), e);
        }
    }

    private static HdbSnapshot readItem(JsonNode item) {
        Instant dataAsOf = OffsetDateTime.parse(requiredText(item, "timestamp")).toInstant();
        var ids = new HashSet<String>();
        var cars = new HashMap<String, CarAvailability>();
        for (JsonNode row : requiredArray(item, "carpark_data")) {
            String id = requiredText(row, "carpark_number");
            ids.add(id);
            Instant updatedAt = rowTimestamp(row.path("update_datetime").stringValue(""));
            for (JsonNode lot : requiredArray(row, "carpark_info")) {
                String type = requiredText(lot, "lot_type");
                int available = lotCount(lot, "lots_available");
                int total = lotCount(lot, "total_lots");
                if ("C".equals(type)) {
                    cars.merge(id, new CarAvailability(available, total, updatedAt), (existing, candidate) -> {
                        if (existing.lotsAvailable() != candidate.lotsAvailable()
                                || existing.totalLots() != candidate.totalLots()) {
                            LOGGER.warn("Conflicting HDB car lots for {}; choosing the lower available count", id);
                        }
                        return candidate.lotsAvailable() < existing.lotsAvailable() ? candidate : existing;
                    });
                }
            }
        }
        return new HdbSnapshot(dataAsOf, Set.copyOf(ids), Map.copyOf(cars));
    }

    private static JsonNode requiredArray(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (!value.isArray() || value.isEmpty()) {
            throw new IllegalArgumentException(field + " must be a nonempty array");
        }
        return value;
    }

    private static String requiredText(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (!value.isString() || value.stringValue().isBlank()) {
            throw new IllegalArgumentException(field + " must be nonblank text");
        }
        return value.stringValue().strip();
    }

    private static int lotCount(JsonNode node, String field) {
        JsonNode value = node.path(field);
        int count;
        if (value.isIntegralNumber() && value.canConvertToInt()) {
            count = value.intValue();
        } else if (value.isString()) {
            count = Integer.parseInt(value.stringValue().strip());
        } else {
            throw new IllegalArgumentException(field + " must be an integer");
        }
        if (count < 0) {
            throw new IllegalArgumentException(field + " must be nonnegative");
        }
        return count;
    }

    private static Instant rowTimestamp(String value) {
        if (value.isBlank()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(value).toInstant();
        } catch (DateTimeParseException noOffset) {
            try {
                // HDB row timestamps can omit an offset. Assume Singapore local time.
                return LocalDateTime.parse(value).atZone(SINGAPORE).toInstant();
            } catch (DateTimeParseException invalid) {
                return null;
            }
        }
    }

    record CarAvailability(int lotsAvailable, int totalLots, Instant availabilityUpdatedAt) {
    }
}
