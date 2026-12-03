package com.parkingavailability;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.json.JsonMapper;

import static org.hamcrest.Matchers.closeTo;
import static org.hamcrest.Matchers.greaterThan;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class NearbyCarParksControllerTest {

    private static final String URL = "/carparks/nearby";
    private static final Instant DATA_AS_OF = Instant.parse("2026-12-03T02:00:00Z");

    private static CarParkCatalog catalog;

    @TempDir
    Path directory;

    private Path snapshotPath;
    private byte[] payload;
    private AvailabilityService availability;
    private MockMvc mvc;

    @BeforeAll
    static void loadCatalog() throws IOException {
        catalog = new CarParkCatalog();
    }

    @BeforeEach
    void setUp() {
        snapshotPath = directory.resolve("snapshot.json");
        availability = new AvailabilityService(() -> {
            if (payload == null) {
                throw new IOException("Fixture upstream failure");
            }
            return payload;
        }, snapshotPath, Clock.fixed(DATA_AS_OF.plusSeconds(60), ZoneOffset.UTC));
        mvc = mvcWith(availability);
    }

    @Test
    void sortsByProximityBeforeIdAndReturnsDistanceInMeters() throws Exception {
        refresh("initial.json");

        mvc.perform(at("ACM").param("radiusMeters", "5000"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalResults").value(2))
                .andExpect(jsonPath("$.results[0].id").value("ACM"))
                .andExpect(jsonPath("$.results[0].distanceMeters").value(closeTo(0, 0.001)))
                .andExpect(jsonPath("$.results[1].id").value("ACB"))
                .andExpect(jsonPath("$.results[1].distanceMeters").value(greaterThan(4_000.0)));
    }

    @Test
    void includesTheRadiusBoundaryAndExcludesTheSameParkJustOutside() throws Exception {
        refresh("initial.json");
        var carPark = catalog.carParksById().get("ACB");
        double latitude = carPark.latitude() - 0.005;
        double longitude = carPark.longitude();

        String body = mvc.perform(at(latitude, longitude))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.results[0].id").value("ACB"))
                .andExpect(jsonPath("$.results[0].distanceMeters").value(closeTo(555.975, 0.01)))
                .andReturn().getResponse().getContentAsString();
        double distance = new JsonMapper().readTree(body).path("results").get(0).path("distanceMeters").doubleValue();

        mvc.perform(at(latitude, longitude).param("radiusMeters", Double.toString(distance)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.results[0].id").value("ACB"));
        mvc.perform(at(latitude, longitude).param("radiusMeters", Double.toString(Math.nextDown(distance))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.results").isEmpty());
    }

    @Test
    void usesTheDefaultRadiusAndPageSize() throws Exception {
        refresh("initial.json");

        mvc.perform(at("ACB"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.pageSize").value(20))
                .andExpect(jsonPath("$.totalResults").value(1))
                .andExpect(jsonPath("$.results[0].id").value("ACB"));
    }

    @Test
    void paginatesAfterSortingAndHandlesPagesPastTheEnd() throws Exception {
        refresh("initial.json");

        mvc.perform(at("ACM").param("radiusMeters", "5000").param("pageSize", "1").param("page", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.pageSize").value(1))
                .andExpect(jsonPath("$.totalResults").value(2))
                .andExpect(jsonPath("$.results.length()").value(1))
                .andExpect(jsonPath("$.results[0].id").value("ACM"));
        mvc.perform(at("ACM").param("radiusMeters", "5000").param("pageSize", "1").param("page", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(2))
                .andExpect(jsonPath("$.totalResults").value(2))
                .andExpect(jsonPath("$.results.length()").value(1))
                .andExpect(jsonPath("$.results[0].id").value("ACB"));
        mvc.perform(at("ACM").param("radiusMeters", "5000").param("pageSize", "100")
                        .param("page", Integer.toString(Integer.MAX_VALUE)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalResults").value(2))
                .andExpect(jsonPath("$.results").isEmpty());
    }

    @Test
    void returnsOnlyPositiveCarAvailabilityForIdsInTheStaticDirectory() throws Exception {
        String fixture = new String(fixture("initial.json"), StandardCharsets.UTF_8);
        payload = fixture.replace("\"ACM\"", "\"UNKNOWN\"").getBytes(StandardCharsets.UTF_8);
        availability.refresh();

        mvc.perform(at("ACB").param("radiusMeters", "5000"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalResults").value(1))
                .andExpect(jsonPath("$.results[0].id").value("ACB"))
                .andExpect(jsonPath("$.results[0].lotsAvailable").value(8))
                .andExpect(jsonPath("$.results[0].totalLots").value(40));

        refresh("reduced-zero.json");
        mvc.perform(at("ACB").param("radiusMeters", "5000"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dataAsOf").value("2026-12-03T02:01:00Z"))
                .andExpect(jsonPath("$.totalResults").value(0))
                .andExpect(jsonPath("$.results").isEmpty());
    }

    @Test
    void includesAnOlderRowTimestampWithoutChangingEligibilityOrFeedFreshness() throws Exception {
        refresh("initial.json");
        var carPark = catalog.carParksById().get("ACB");

        mvc.perform(at("ACB").param("radiusMeters", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dataAsOf").value("2026-12-03T02:00:00Z"))
                .andExpect(jsonPath("$.stale").value(false))
                .andExpect(jsonPath("$.results[0].id").value("ACB"))
                .andExpect(jsonPath("$.results[0].address").value(carPark.address()))
                .andExpect(jsonPath("$.results[0].latitude").value(closeTo(carPark.latitude(), 0.000001)))
                .andExpect(jsonPath("$.results[0].longitude").value(closeTo(carPark.longitude(), 0.000001)))
                .andExpect(jsonPath("$.results[0].availabilityUpdatedAt").value("2026-12-02T23:00:00Z"));

        payload = null;
        availability.refresh();
        mvc.perform(at("ACB"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dataAsOf").value("2026-12-03T02:00:00Z"))
                .andExpect(jsonPath("$.stale").value(true))
                .andExpect(jsonPath("$.results[0].id").value("ACB"));
    }

    @Test
    void omitsAnUnparseableRowTimestampWithoutDroppingTheResult() throws Exception {
        String fixture = new String(fixture("initial.json"), StandardCharsets.UTF_8);
        payload = fixture.replace("2026-12-03T07:00:00", "unparseable").getBytes(StandardCharsets.UTF_8);
        availability.refresh();

        mvc.perform(at("ACB"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.results[0].id").value("ACB"))
                .andExpect(jsonPath("$.results[0].availabilityUpdatedAt").doesNotHaveJsonPath());
    }

    @Test
    void returnsAnEmptyPageForValidCoordinatesOutsideCoverage() throws Exception {
        refresh("initial.json");

        mvc.perform(at(90, -180))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dataAsOf").value("2026-12-03T02:00:00Z"))
                .andExpect(jsonPath("$.stale").value(false))
                .andExpect(jsonPath("$.totalResults").value(0))
                .andExpect(jsonPath("$.results").isEmpty());
    }

    @Test
    void returns503BeforeTheFirstUsableSnapshotAndAtExpiry() throws Exception {
        mvc.perform(at("ACB")).andExpect(status().isServiceUnavailable());

        refresh("initial.json");
        var expired = new AvailabilityService(() -> payload, snapshotPath,
                Clock.fixed(DATA_AS_OF.plusSeconds(300), ZoneOffset.UTC));
        mvcWith(expired).perform(at("ACB")).andExpect(status().isServiceUnavailable());
    }

    @Test
    void requiresBothCoordinates() throws Exception {
        mvc.perform(get(URL).param("latitude", "1.3")).andExpect(status().isBadRequest());
        mvc.perform(get(URL).param("longitude", "103.85")).andExpect(status().isBadRequest());
    }

    @ParameterizedTest
    @CsvSource({
            "latitude, NaN", "latitude, -90.01", "latitude, 90.01", "latitude, ''",
            "longitude, Infinity", "longitude, 180.01", "longitude, -180.01", "longitude, abc",
            "radiusMeters, 0.99", "radiusMeters, 5000.01", "radiusMeters, ''", "radiusMeters, nope",
            "page, 0", "page, 1.5", "page, 2147483648",
            "pageSize, 0", "pageSize, 101", "pageSize, ''"
    })
    void rejectsInvalidParameters(String name, String value) throws Exception {
        var request = get(URL).param(name, value);
        if (!"latitude".equals(name)) {
            request.param("latitude", "1.3");
        }
        if (!"longitude".equals(name)) {
            request.param("longitude", "103.85");
        }
        mvc.perform(request).andExpect(status().isBadRequest());
    }

    private void refresh(String filename) throws IOException {
        payload = fixture(filename);
        availability.refresh();
    }

    private static byte[] fixture(String filename) throws IOException {
        try (var stream = NearbyCarParksControllerTest.class.getResourceAsStream("/hdb/" + filename)) {
            return stream.readAllBytes();
        }
    }

    private static MockMvc mvcWith(AvailabilityService service) {
        return MockMvcBuilders.standaloneSetup(new NearbyCarParksController(catalog, service)).build();
    }

    private static MockHttpServletRequestBuilder at(String id) {
        var center = catalog.carParksById().get(id);
        return at(center.latitude(), center.longitude());
    }

    private static MockHttpServletRequestBuilder at(double latitude, double longitude) {
        return get(URL).param("latitude", Double.toString(latitude)).param("longitude", Double.toString(longitude));
    }
}
