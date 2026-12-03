package com.parkingavailability;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class CarParkCatalogTest {

    @Test
    void loadsAndConvertsTheBundledHdbDirectory() throws Exception {
        var carParks = new CarParkCatalog().carParksById();
        var carPark = carParks.get("ACB");
        var expected = new Svy21Converter().toWgs84(30314.7936, 31490.4942);

        assertEquals(2_276, carParks.size());
        assertNotNull(carPark);
        assertEquals("BLK 270/271 ALBERT CENTRE BASEMENT CAR PARK", carPark.address());
        assertEquals(expected.latitude(), carPark.latitude());
        assertEquals(expected.longitude(), carPark.longitude());
    }
}
