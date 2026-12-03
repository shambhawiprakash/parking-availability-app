package com.parkingavailability;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentMatchers;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AvailabilityConfigurationTest {

    @Test
    void springStartsPollingAndPersistsTheFixtureToTheConfiguredPath(@TempDir Path directory) throws Exception {
        Path snapshotPath = directory.resolve("configured/snapshot.json");
        byte[] payload;
        try (var fixture = getClass().getResourceAsStream("/hdb/initial.json")) {
            payload = new String(fixture.readAllBytes(), StandardCharsets.UTF_8)
                    .replace("2026-12-03T10:00:00+08:00", Instant.now().toString())
                    .getBytes(StandardCharsets.UTF_8);
        }

        HttpClient http = mock();
        HttpResponse<byte[]> response = mock();
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn(payload);
        when(http.sendAsync(any(HttpRequest.class), ArgumentMatchers.<HttpResponse.BodyHandler<byte[]>>any()))
                .thenReturn(CompletableFuture.completedFuture(response));

        try (var context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("fixture",
                    Map.of("availability.snapshot.path", snapshotPath.toString())));
            context.addBeanFactoryPostProcessor(factory -> factory.registerSingleton("availabilityHttpClient", http));
            context.register(AvailabilityConfiguration.class);
            context.refresh();

            var service = context.getBean(AvailabilityService.class);
            await().until(() -> service.current().isPresent());
            assertFalse(service.current().orElseThrow().stale());
            assertArrayEquals(payload, Files.readAllBytes(snapshotPath));
        }
    }
}
