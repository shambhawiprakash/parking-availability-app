package com.parkingavailability;

import java.io.IOException;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AvailabilityServiceTest {

    private static final Instant FIRST_TIMESTAMP = Instant.parse("2026-12-03T02:00:00Z");
    private static final Instant SECOND_TIMESTAMP = FIRST_TIMESTAMP.plusSeconds(60);

    @TempDir
    Path directory;

    private final TestClock clock = new TestClock();
    private final StubSource source = new StubSource();
    private Path file;
    private AvailabilityService service;

    @BeforeEach
    void startWithoutASnapshot() {
        file = directory.resolve("data/snapshot.json");
        service = new AvailabilityService(source, file, clock);
    }

    @Test
    void availabilityIsEmptyUntilFirstUsableSnapshotAndAtExpiry() throws IOException {
        assertTrue(service.current().isEmpty());
        source.failure = new IOException("HDB unavailable");
        service.refresh();
        assertTrue(service.current().isEmpty());
        assertFalse(Files.exists(file));

        source.failure = null;
        acceptInitialSnapshot();
        clock.now = FIRST_TIMESTAMP.plusSeconds(300).minusNanos(1);
        assertTrue(service.current().isPresent());
        clock.now = FIRST_TIMESTAMP.plusSeconds(300);
        assertTrue(service.current().isEmpty());
    }

    @Test
    void timeoutAndNonNewerResponsesPreserveStaleStateAndOriginalExpiry() throws IOException {
        acceptInitialSnapshot();
        source.failure = new HttpTimeoutException("fixture timeout");
        clock.now = FIRST_TIMESTAMP.plusSeconds(60);
        service.refresh();
        assertRetained();

        source.failure = null;
        source.payload = fixture("initial.json");
        service.refresh();
        assertRetained();
        source.payload = initialText().replace("10:00:00+08:00", "09:59:00+08:00")
                .getBytes(StandardCharsets.UTF_8);
        service.refresh();
        assertRetained();

        clock.now = FIRST_TIMESTAMP.plusSeconds(300);
        assertTrue(service.current().isEmpty());
    }

    @ParameterizedTest
    @MethodSource("invalidPayloads")
    void invalidResponsesPreserveTheValidatedSnapshot(String payload) throws IOException {
        acceptInitialSnapshot();
        source.payload = payload.getBytes(StandardCharsets.UTF_8);
        service.refresh();
        assertRetained();
    }

    private static Stream<String> invalidPayloads() throws IOException {
        String newer = initialText().replace("10:00:00+08:00", "10:01:00+08:00");
        return Stream.of("", "{", "{\"items\":[]}", "{}",
                newer + " {}",
                newer.replace("10:01:00+08:00", "10:01:00"),
                newer.replace("10:01:00+08:00", "invalid"),
                newer.replace("\"timestamp\"", "\"no_timestamp\""),
                newer.replace("\"carpark_data\"", "\"no_carpark_data\""),
                "{\"items\":[{\"timestamp\":\"2026-12-03T10:01:00+08:00\",\"carpark_data\":[]}]}",
                newer.replace("\"ACB\"", "\" \""),
                newer.replace("\"carpark_info\"", "\"no_carpark_info\""),
                newer.replace("\"8\"", "\"unknown\""),
                newer.replace("\"8\"", "\"-1\""));
    }

    @Test
    void restoresAsStaleAndReplacesWithNewerSnapshotEvenWithFewerIdsAndZeroLots() throws IOException {
        acceptInitialSnapshot();
        clock.now = SECOND_TIMESTAMP;
        service = new AvailabilityService(source, file, clock);
        assertRetained();

        service.refresh();
        assertRetained();

        source.payload = fixture("reduced-zero.json");
        service.refresh();
        var updated = service.current().orElseThrow();
        assertFalse(updated.stale());
        assertEquals(SECOND_TIMESTAMP, updated.snapshot().dataAsOf());
        assertEquals(Set.of("ACB"), updated.snapshot().carParkIds());
        assertEquals(Set.of("ACB"), updated.snapshot().cars().keySet());
        assertEquals(0, updated.snapshot().cars().get("ACB").lotsAvailable());
        assertNull(updated.snapshot().cars().get("ACB").availabilityUpdatedAt());
        assertArrayEquals(source.payload, Files.readAllBytes(file));

        var restored = new AvailabilityService(source, file, clock).current().orElseThrow();
        assertTrue(restored.stale());
        assertEquals(updated.snapshot(), restored.snapshot());
    }

    @Test
    void expiredOrCorruptFilesAreUnavailableOnRestart() throws IOException {
        acceptInitialSnapshot();
        clock.now = FIRST_TIMESTAMP.plusSeconds(300);
        assertTrue(new AvailabilityService(source, file, clock).current().isEmpty());

        Files.writeString(file, "{");
        clock.now = FIRST_TIMESTAMP;
        assertTrue(new AvailabilityService(source, file, clock).current().isEmpty());

        service = new AvailabilityService(source, file, clock);
        acceptInitialSnapshot();
    }

    @Test
    void failedAtomicReplacementKeepsPreviousStateAndCleansUpTemporaryFile() throws IOException {
        acceptInitialSnapshot();
        Path savedFile = file.resolveSibling("saved.json");
        Files.move(file, savedFile);
        Files.createDirectory(file);
        Files.writeString(file.resolve("blocker"), "block replacement");

        clock.now = SECOND_TIMESTAMP;
        source.payload = fixture("reduced-zero.json");
        service.refresh();
        var retained = service.current().orElseThrow();
        assertTrue(retained.stale());
        assertEquals(FIRST_TIMESTAMP, retained.snapshot().dataAsOf());
        assertArrayEquals(fixture("initial.json"), Files.readAllBytes(savedFile));
        try (var entries = Files.list(file.getParent())) {
            assertEquals(Set.of("snapshot.json", "saved.json"),
                    entries.map(path -> path.getFileName().toString()).collect(Collectors.toSet()));
        }

        Files.delete(file.resolve("blocker"));
        Files.delete(file);
        Files.move(savedFile, file);
        service.refresh();
        assertFalse(service.current().orElseThrow().stale());
        assertEquals(SECOND_TIMESTAMP, service.current().orElseThrow().snapshot().dataAsOf());
    }

    @Test
    void olderRowTimeDoesNotDiscardCarLotsAndNonCarRowsDoNotOverwriteThem() throws IOException {
        acceptInitialSnapshot();
        var cars = service.current().orElseThrow().snapshot().cars();
        assertEquals(Set.of("ACB", "ACM"), cars.keySet());
        assertEquals(8, cars.get("ACB").lotsAvailable());
        assertEquals(Instant.parse("2026-12-02T23:00:00Z"), cars.get("ACB").availabilityUpdatedAt());
        assertEquals(Instant.parse("2026-12-03T01:59:45Z"), cars.get("ACM").availabilityUpdatedAt());
    }

    @Test
    void conflictingPassengerCarRowsUseLowestAvailability() throws IOException {
        source.payload = initialText().replace("\"lot_type\": \"Y\"", "\"lot_type\": \"C\"")
                .getBytes(StandardCharsets.UTF_8);
        service.refresh();

        var record = service.current().orElseThrow().snapshot().cars().get("ACB");
        assertEquals(4, record.lotsAvailable());
        assertEquals(7, record.totalLots());
    }

    private void acceptInitialSnapshot() throws IOException {
        source.payload = fixture("initial.json");
        service.refresh();
        var current = service.current().orElseThrow();
        assertFalse(current.stale());
        assertEquals(FIRST_TIMESTAMP, current.snapshot().dataAsOf());
        assertEquals(Set.of("ACB", "ACM", "AH1"), current.snapshot().carParkIds());
        assertArrayEquals(source.payload, Files.readAllBytes(file));
    }

    private void assertRetained() throws IOException {
        var retained = service.current().orElseThrow();
        assertTrue(retained.stale());
        assertEquals(FIRST_TIMESTAMP, retained.snapshot().dataAsOf());
        assertEquals(8, retained.snapshot().cars().get("ACB").lotsAvailable());
        assertArrayEquals(fixture("initial.json"), Files.readAllBytes(file));
    }

    private static byte[] fixture(String name) throws IOException {
        try (var stream = AvailabilityServiceTest.class.getResourceAsStream("/hdb/" + name)) {
            return stream.readAllBytes();
        }
    }

    private static String initialText() throws IOException {
        return new String(fixture("initial.json"), StandardCharsets.UTF_8);
    }

    private static final class StubSource implements AvailabilityService.Source {

        private byte[] payload;
        private IOException failure;

        @Override
        public byte[] fetch() throws IOException {
            if (failure != null) {
                throw failure;
            }
            return payload;
        }
    }

    private static final class TestClock extends Clock {

        private Instant now = FIRST_TIMESTAMP;

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return Clock.fixed(now, zone);
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
