package com.example.trino.udf;

import io.trino.spi.function.Description;
import io.trino.spi.function.ScalarFunction;
import io.trino.spi.function.SqlType;

import static io.trino.spi.type.StandardTypes.DOUBLE;

@ScalarFunction("haversine_km")
@Description("Great-circle distance in kilometres between two points, given in degrees")
public final class DistanceFunctions
{
    private static final double EARTH_RADIUS_KM = 6371.0;

    private DistanceFunctions() {}

    @SqlType(DOUBLE)
    public static double haversineKm(
            @SqlType(DOUBLE) double fromLatitude,
            @SqlType(DOUBLE) double fromLongitude,
            @SqlType(DOUBLE) double toLatitude,
            @SqlType(DOUBLE) double toLongitude)
    {
        double dLat = Math.toRadians(toLatitude - fromLatitude);
        double dLon = Math.toRadians(toLongitude - fromLongitude);
        double a = Math.pow(Math.sin(dLat / 2), 2)
                + Math.cos(Math.toRadians(fromLatitude)) * Math.cos(Math.toRadians(toLatitude)) * Math.pow(Math.sin(dLon / 2), 2);
        return 2 * EARTH_RADIUS_KM * Math.asin(Math.sqrt(a));
    }
}
