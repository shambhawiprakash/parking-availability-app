package com.parkingavailability;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
final class NearbyCarParksController {

    private static final double EARTH_RADIUS_METERS = 6_371_000;
    private static final double DEFAULT_RADIUS_METERS = 1_000;
    private static final int DEFAULT_PAGE_SIZE = 20;

    private final CarParkCatalog catalog;
    private final AvailabilityService availability;

    NearbyCarParksController(CarParkCatalog catalog, AvailabilityService availability) {
        this.catalog = catalog;
        this.availability = availability;
    }

    @GetMapping("/carparks/nearby")
    NearbyResponse nearby(
            @RequestParam("latitude") String latitude,
            @RequestParam("longitude") String longitude,
            @RequestParam(value = "radiusMeters", required = false) String radiusMeters,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "pageSize", required = false) String pageSize) {
        double centerLatitude = decimalInRange(latitude, "latitude", -90, 90);
        double centerLongitude = decimalInRange(longitude, "longitude", -180, 180);
        double radius = radiusMeters == null ? DEFAULT_RADIUS_METERS
                : decimalInRange(radiusMeters, "radiusMeters", 1, 5_000);
        int pageNumber = page == null ? 1 : integerInRange(page, "page", Integer.MAX_VALUE);
        int size = pageSize == null ? DEFAULT_PAGE_SIZE : integerInRange(pageSize, "pageSize", 100);

        var status = availability.current().orElseThrow(() -> new ResponseStatusException(
                HttpStatus.SERVICE_UNAVAILABLE, "No usable car park availability snapshot"));
        var matches = findMatches(status.snapshot(), centerLatitude, centerLongitude, radius);
        long offset = (long) (pageNumber - 1) * size;
        int start = (int) Math.min(offset, matches.size());
        int end = Math.min(start + size, matches.size());
        return new NearbyResponse(status.snapshot().dataAsOf(), status.stale(),
                pageNumber, size, matches.size(), matches.subList(start, end));
    }

    private List<NearbyCarPark> findMatches(HdbSnapshot snapshot, double latitude, double longitude, double radius) {
        var matches = new ArrayList<NearbyCarPark>();
        var directory = catalog.carParksById();
        for (var entry : snapshot.cars().entrySet()) {
            var lots = entry.getValue();
            var carPark = directory.get(entry.getKey());
            if (carPark == null || lots.lotsAvailable() == 0) {
                continue;
            }
            double distance = distanceMeters(latitude, longitude, carPark.latitude(), carPark.longitude());
            if (distance <= radius) {
                matches.add(new NearbyCarPark(carPark.id(), carPark.address(), carPark.latitude(),
                        carPark.longitude(), distance, lots.lotsAvailable(), lots.totalLots(),
                        lots.availabilityUpdatedAt()));
            }
        }
        matches.sort(Comparator.comparingDouble(NearbyCarPark::distanceMeters).thenComparing(NearbyCarPark::id));
        return matches;
    }

    private static double distanceMeters(double latitude, double longitude, double otherLatitude,
                                         double otherLongitude) {
        double halfLatitudeDelta = Math.toRadians(otherLatitude - latitude) / 2;
        double halfLongitudeDelta = Math.toRadians(otherLongitude - longitude) / 2;
        double sinLatitude = Math.sin(halfLatitudeDelta);
        double sinLongitude = Math.sin(halfLongitudeDelta);
        double haversine = sinLatitude * sinLatitude + Math.cos(Math.toRadians(latitude))
                * Math.cos(Math.toRadians(otherLatitude)) * sinLongitude * sinLongitude;
        return 2 * EARTH_RADIUS_METERS * Math.asin(Math.sqrt(Math.min(1, haversine)));
    }

    private static double decimalInRange(String input, String parameter, int min, int max) {
        String reason = parameter + " must be a decimal between " + min + " and " + max;
        BigDecimal decimal;
        try {
            decimal = new BigDecimal(input.strip());
        } catch (NumberFormatException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, reason, e);
        }
        if (decimal.compareTo(BigDecimal.valueOf(min)) < 0 || decimal.compareTo(BigDecimal.valueOf(max)) > 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
        }
        return decimal.doubleValue();
    }

    private static int integerInRange(String input, String parameter, int max) {
        String reason = parameter + " must be an integer between 1 and " + max;
        int number;
        try {
            number = Integer.parseInt(input.strip());
        } catch (NumberFormatException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, reason, e);
        }
        if (number < 1 || number > max) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
        }
        return number;
    }

    record NearbyResponse(Instant dataAsOf, boolean stale, int page, int pageSize, int totalResults,
                          List<NearbyCarPark> results) {
    }

    record NearbyCarPark(String id, String address, double latitude, double longitude, double distanceMeters,
                         int lotsAvailable, int totalLots,
                         @JsonInclude(JsonInclude.Include.NON_NULL) Instant availabilityUpdatedAt) {
    }
}
