package com.example.trino.udf;

import io.trino.spi.function.AccumulatorState;

public interface WeightedSumState
        extends AccumulatorState
{
    double getSum();

    void setSum(double value);

    double getWeight();

    void setWeight(double value);
}
