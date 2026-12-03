package com.parkingavailability;

import java.net.URI;
import java.net.http.HttpClient;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
class AvailabilityConfiguration {

    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(5);

    @Bean
    HttpClient availabilityHttpClient() {
        return HttpClient.newBuilder().connectTimeout(REQUEST_TIMEOUT).build();
    }

    @Bean
    AvailabilityService availabilityService(
            HttpClient availabilityHttpClient,
            @Value("${availability.url:https://api.data.gov.sg/v1/transport/carpark-availability}") URI url,
            @Value("${availability.snapshot.path:data/hdb-availability.json}") Path path) {
        var source = new HdbAvailabilityClient(availabilityHttpClient, url, REQUEST_TIMEOUT);
        return new AvailabilityService(source::fetch, path, Clock.systemUTC());
    }
}
