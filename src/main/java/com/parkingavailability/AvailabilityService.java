package com.parkingavailability;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

final class AvailabilityService {

    private static final Logger LOGGER = LoggerFactory.getLogger(AvailabilityService.class);
    private static final Duration LIFETIME = Duration.ofMinutes(5);

    private final Source source;
    private final Path file;
    private final Clock clock;

    private volatile SnapshotStatus latest;

    AvailabilityService(Source source, Path file, Clock clock) {
        this.source = source;
        this.file = file.toAbsolutePath();
        this.clock = clock;
        restore();
    }

    Optional<SnapshotStatus> current() {
        SnapshotStatus status = latest;
        if (status == null || !clock.instant().isBefore(status.snapshot().dataAsOf().plus(LIFETIME))) {
            return Optional.empty();
        }
        return Optional.of(status);
    }

    @Scheduled(fixedRate = 60, timeUnit = TimeUnit.SECONDS)
    synchronized void refresh() {
        SnapshotStatus previous = latest;
        try {
            byte[] payload = source.fetch();
            HdbSnapshot candidate = HdbSnapshot.read(payload);
            if (previous != null && !candidate.dataAsOf().isAfter(previous.snapshot().dataAsOf())) {
                return;
            }

            persist(payload);
            latest = new SnapshotStatus(candidate, false);
            logCoverage(previous, candidate);
        } catch (IOException e) {
            refreshFailed(previous, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            refreshFailed(previous, e);
        }
    }

    private void restore() {
        try {
            HdbSnapshot snapshot = HdbSnapshot.read(Files.readAllBytes(file));
            latest = new SnapshotStatus(snapshot, true);
            LOGGER.info("Restored HDB snapshot from {} with {} car park IDs",
                    snapshot.dataAsOf(), snapshot.carParkIds().size());
        } catch (NoSuchFileException ignored) {
            // There is no saved snapshot on the first start.
        } catch (IOException e) {
            LOGGER.warn("Could not restore HDB snapshot: {}", e.getMessage());
        }
    }

    private void persist(byte[] payload) throws IOException {
        Path directory = Files.createDirectories(file.getParent());
        Path temporaryFile = Files.createTempFile(directory, "hdb-availability-", ".tmp");
        try {
            Files.write(temporaryFile, payload);
            Files.move(temporaryFile, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporaryFile);
        }
    }

    private void refreshFailed(SnapshotStatus previous, Exception failure) {
        if (previous != null) {
            latest = new SnapshotStatus(previous.snapshot(), true);
        }
        LOGGER.warn("HDB availability refresh failed: {}", failure.getMessage());
    }

    private static void logCoverage(SnapshotStatus previous, HdbSnapshot candidate) {
        Set<String> currentIds = candidate.carParkIds();
        if (previous == null) {
            LOGGER.info("Accepted HDB snapshot from {} with {} car park IDs", candidate.dataAsOf(), currentIds.size());
            return;
        }

        Set<String> previousIds = previous.snapshot().carParkIds();
        var added = new TreeSet<>(currentIds);
        added.removeAll(previousIds);
        var removed = new TreeSet<>(previousIds);
        removed.removeAll(currentIds);
        LOGGER.info("Accepted HDB snapshot from {} with {} car park IDs; added {}, removed {}",
                candidate.dataAsOf(), currentIds.size(), added, removed);
    }

    @FunctionalInterface
    interface Source {
        byte[] fetch() throws IOException, InterruptedException;
    }

    record SnapshotStatus(HdbSnapshot snapshot, boolean stale) {
    }
}
