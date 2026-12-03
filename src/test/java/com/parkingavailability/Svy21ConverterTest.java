package com.parkingavailability;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Svy21ConverterTest {

    // Published example for 3414 to 4326 at https://www.onemap.gov.sg/apidocs/coordinate
    private static final double EASTING = 28983.788791079794;
    private static final double NORTHING = 33554.5098132845;
    private static final double LATITUDE = 1.3197295716669164;
    private static final double LONGITUDE = 103.84215843333567;
    private static final double TOLERANCE_DEGREES = 0.00001;

    private final Svy21Converter converter = new Svy21Converter();

    @Test
    void convertsTheOfficialOneMapReferencePair() {
        var coordinates = converter.toWgs84(EASTING, NORTHING);

        assertEquals(LATITUDE, coordinates.latitude(), TOLERANCE_DEGREES);
        assertEquals(LONGITUDE, coordinates.longitude(), TOLERANCE_DEGREES);
    }

    @Test
    void reversingEastingAndNorthingChangesTheLocation() {
        var coordinates = converter.toWgs84(NORTHING, EASTING);

        assertTrue(Math.abs(coordinates.latitude() - LATITUDE) > 0.01);
        assertTrue(Math.abs(coordinates.longitude() - LONGITUDE) > 0.01);
    }
}
