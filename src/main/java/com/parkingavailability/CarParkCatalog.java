package com.parkingavailability;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import org.apache.commons.csv.CSVFormat;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

@Component
public final class CarParkCatalog {

    private static final Logger LOGGER = LoggerFactory.getLogger(CarParkCatalog.class);
    private static final String RESOURCE = "hdb-carpark-information.csv";

    private final Map<String, CarPark> carParksById;

    public CarParkCatalog() throws IOException {
        var format = CSVFormat.DEFAULT.builder()
                .setHeader()
                .setSkipHeaderRecord(true)
                .setTrim(true)
                .get();
        var converter = new Svy21Converter();
        var carParks = new HashMap<String, CarPark>();

        try (var reader = new InputStreamReader(new ClassPathResource(RESOURCE).getInputStream(),
                StandardCharsets.UTF_8);
             var records = format.parse(reader)) {
            for (var record : records) {
                String id = record.get("car_park_no");
                String address = record.get("address");
                var coordinates = converter.toWgs84(
                        Double.parseDouble(record.get("x_coord")),
                        Double.parseDouble(record.get("y_coord")));
                if (id.isBlank() || address.isBlank()) {
                    throw new IllegalStateException("Missing car park ID or address in CSV record "
                            + record.getRecordNumber());
                }
                var carPark = new CarPark(id, address, coordinates.latitude(), coordinates.longitude());
                if (carParks.putIfAbsent(id, carPark) != null) {
                    throw new IllegalStateException("Duplicate HDB car park ID " + id);
                }
            }
        }

        if (carParks.isEmpty()) {
            throw new IllegalStateException("Bundled HDB car park directory is empty");
        }
        carParksById = Map.copyOf(carParks);
        LOGGER.info("Loaded {} HDB car parks from {}", carParksById.size(), RESOURCE);
    }

    public Map<String, CarPark> carParksById() {
        return carParksById;
    }

    public record CarPark(String id, String address, double latitude, double longitude) {
    }
}
