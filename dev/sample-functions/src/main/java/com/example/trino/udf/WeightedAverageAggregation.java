package com.example.trino.udf;

import io.trino.spi.block.BlockBuilder;
import io.trino.spi.function.AggregationFunction;
import io.trino.spi.function.AggregationState;
import io.trino.spi.function.CombineFunction;
import io.trino.spi.function.Description;
import io.trino.spi.function.InputFunction;
import io.trino.spi.function.OutputFunction;
import io.trino.spi.function.SqlType;
import io.trino.spi.type.StandardTypes;

import static io.trino.spi.type.DoubleType.DOUBLE;

@AggregationFunction(value = "weighted_avg", alias = "wavg")
@Description("The average of values, each counted in proportion to its weight")
public final class WeightedAverageAggregation
{
    private WeightedAverageAggregation() {}

    @InputFunction
    public static void input(
            @AggregationState WeightedSumState state,
            @SqlType(StandardTypes.DOUBLE) double value,
            @SqlType(StandardTypes.DOUBLE) double weight)
    {
        state.setSum(state.getSum() + value * weight);
        state.setWeight(state.getWeight() + weight);
    }

    @CombineFunction
    public static void combine(@AggregationState WeightedSumState state, @AggregationState WeightedSumState other)
    {
        state.setSum(state.getSum() + other.getSum());
        state.setWeight(state.getWeight() + other.getWeight());
    }

    @OutputFunction(StandardTypes.DOUBLE)
    public static void output(@AggregationState WeightedSumState state, BlockBuilder out)
    {
        if (state.getWeight() == 0) {
            out.appendNull();
        }
        else {
            DOUBLE.writeDouble(out, state.getSum() / state.getWeight());
        }
    }
}
