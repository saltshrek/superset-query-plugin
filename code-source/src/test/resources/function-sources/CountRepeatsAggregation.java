/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 */
package com.example.udf;

import io.airlift.slice.Slice;
import io.trino.spi.block.BlockBuilder;
import io.trino.spi.function.AggregationFunction;
import io.trino.spi.function.AggregationState;
import io.trino.spi.function.CombineFunction;
import io.trino.spi.function.Description;
import io.trino.spi.function.InputFunction;
import io.trino.spi.function.OutputFunction;
import io.trino.spi.function.SqlType;
import io.trino.spi.type.StandardTypes;

import static io.trino.spi.type.BigintType.BIGINT;

@AggregationFunction("count_repeats")
@Description("How many distinct values occur more than once")
public final class CountRepeatsAggregation
{
    private CountRepeatsAggregation() {}

    @InputFunction
    public static void input(@AggregationState ValueCountsState state, @SqlType(StandardTypes.BIGINT) long value)
    {
        state.add(Long.toString(value));
    }

    @InputFunction
    public static void input(@AggregationState ValueCountsState state, @SqlType(StandardTypes.VARCHAR) Slice value)
    {
        state.add(value.toStringUtf8());
    }

    @CombineFunction
    public static void combine(@AggregationState ValueCountsState state, @AggregationState ValueCountsState other)
    {
        state.merge(other);
    }

    @OutputFunction(StandardTypes.BIGINT)
    public static void output(@AggregationState ValueCountsState state, BlockBuilder out)
    {
        BIGINT.writeLong(out, state.countRepeated());
    }
}
