package com.example.udf;

import io.trino.spi.function.Description;
import io.trino.spi.function.ScalarFunction;
import io.trino.spi.function.SqlType;
import io.trino.spi.type.StandardTypes;

// The backend tests' function source (019): code-source reads it as the
// catalogue of SQL functions.
public final class DistanceFunctions
{
    private DistanceFunctions() {}

    @ScalarFunction("haversine_km")
    @Description("Great-circle distance in kilometres between two points")
    @SqlType(StandardTypes.DOUBLE)
    public static double haversineKm(
            @SqlType(StandardTypes.DOUBLE) double fromLatitude,
            @SqlType(StandardTypes.DOUBLE) double fromLongitude,
            @SqlType(StandardTypes.DOUBLE) double toLatitude,
            @SqlType(StandardTypes.DOUBLE) double toLongitude)
    {
        return 0;
    }
}
