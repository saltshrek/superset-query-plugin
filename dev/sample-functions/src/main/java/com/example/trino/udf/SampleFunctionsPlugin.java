package com.example.trino.udf;

import io.trino.spi.Plugin;

import java.util.Set;

public class SampleFunctionsPlugin
        implements Plugin
{
    @Override
    public Set<Class<?>> getFunctions()
    {
        return Set.of(
                OrderFunctions.class,
                DistanceFunctions.class,
                CustomerFunctions.class,
                WeightedAverageAggregation.class,
                SessionNumberFunction.class);
    }
}
