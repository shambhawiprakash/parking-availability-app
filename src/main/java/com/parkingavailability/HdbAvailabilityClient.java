package com.parkingavailability;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

final class HdbAvailabilityClient {

    private final HttpClient client;
    private final HttpRequest request;
    private final Duration timeout;

    HdbAvailabilityClient(HttpClient client, URI url, Duration timeout) {
        this.client = client;
        this.timeout = timeout;
        request = HttpRequest.newBuilder(url)
                .header("Accept", "application/json")
                .GET()
                .build();
    }

    byte[] fetch() throws IOException, InterruptedException {
        var pending = client.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray());
        HttpResponse<byte[]> response;
        try {
            // Wait for the whole response, including the body.
            response = pending.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            pending.cancel(true);
            throw new HttpTimeoutException("HDB availability request timed out after " + timeout);
        } catch (InterruptedException e) {
            pending.cancel(true);
            throw e;
        } catch (ExecutionException e) {
            throw new IOException("HDB availability request failed", e.getCause());
        }

        int status = response.statusCode();
        if (status < 200 || status >= 300) {
            throw new IOException("HDB availability returned HTTP " + status);
        }
        return response.body();
    }
}
