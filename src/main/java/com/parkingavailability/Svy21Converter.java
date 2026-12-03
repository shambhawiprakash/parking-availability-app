package com.parkingavailability;

import org.locationtech.proj4j.CRSFactory;
import org.locationtech.proj4j.CoordinateTransform;
import org.locationtech.proj4j.CoordinateTransformFactory;
import org.locationtech.proj4j.ProjCoordinate;

final class Svy21Converter {

    private final CoordinateTransform transform;

    Svy21Converter() {
        var crsFactory = new CRSFactory();
        transform = new CoordinateTransformFactory().createTransform(
                crsFactory.createFromName("EPSG:3414"),
                crsFactory.createFromName("EPSG:4326"));
    }

    Wgs84Coordinates toWgs84(double easting, double northing) {
        if (!Double.isFinite(easting) || !Double.isFinite(northing)) {
            throw new IllegalArgumentException("SVY21 coordinates must be finite");
        }

        var result = transform.transform(new ProjCoordinate(easting, northing), new ProjCoordinate());
        return new Wgs84Coordinates(result.y, result.x);
    }

    record Wgs84Coordinates(double latitude, double longitude) {
    }
}
