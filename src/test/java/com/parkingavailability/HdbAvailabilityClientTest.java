package com.parkingavailability;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HdbAvailabilityClientTest {

    private static final URI URL = URI.create("https://fixture.invalid/availability");
    private final HttpClient http = mock(HttpClient.class);
    private final HdbAvailabilityClient source = new HdbAvailabilityClient(http, URL, Duration.ofMillis(100));

    @Test
    void fetchesTheResponseBodyAndRejectsRateLimiting() throws Exception {
        HttpResponse<byte[]> success = mock();
        HttpResponse<byte[]> rateLimited = mock();
        byte[] payload;
        try (var fixture = getClass().getResourceAsStream("/hdb/initial.json")) {
            payload = fixture.readAllBytes();
        }
        when(success.statusCode()).thenReturn(200);
        when(success.body()).thenReturn(payload);
        when(rateLimited.statusCode()).thenReturn(429);
        when(http.sendAsync(any(HttpRequest.class), ArgumentMatchers.<HttpResponse.BodyHandler<byte[]>>any()))
                .thenReturn(CompletableFuture.completedFuture(success))
                .thenReturn(CompletableFuture.completedFuture(rateLimited));

        assertArrayEquals(payload, source.fetch());
        verify(http).sendAsync(argThat(request -> request.uri().equals(URL)
                && request.method().equals("GET")), ArgumentMatchers.<HttpResponse.BodyHandler<byte[]>>any());
        var failure = assertThrows(IOException.class, source::fetch);
        assertTrue(failure.getMessage().contains("429"));
    }

    @Test
    void timesOutAndCancelsAnUnfinishedResponse() {
        var pending = new CompletableFuture<HttpResponse<byte[]>>();
        when(http.sendAsync(any(HttpRequest.class), ArgumentMatchers.<HttpResponse.BodyHandler<byte[]>>any()))
                .thenReturn(pending);

        assertThrows(HttpTimeoutException.class, source::fetch);
        assertTrue(pending.isCancelled());
    }
}
