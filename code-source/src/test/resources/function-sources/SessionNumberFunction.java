/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 */
package com.example.udf;

import io.trino.spi.block.BlockBuilder;
import io.trino.spi.function.Description;
import io.trino.spi.function.ValueWindowFunction;
import io.trino.spi.function.WindowFunctionSignature;

import java.util.List;

import static io.trino.spi.type.BigintType.BIGINT;

@WindowFunctionSignature(name = "session_number", returnType = "bigint", argumentTypes = {"timestamp(3)", "bigint"})
@Description("Numbers each row's session, starting a new one when the gap from the previous row exceeds the given seconds")
public class SessionNumberFunction
        extends ValueWindowFunction
{
    private final int timeChannel;
    private final int gapChannel;
    private long session;
    private long previous;

    public SessionNumberFunction(List<Integer> argumentChannels)
    {
        this.timeChannel = argumentChannels.get(0);
        this.gapChannel = argumentChannels.get(1);
    }

    @Override
    public void reset()
    {
        session = 0;
        previous = Long.MIN_VALUE;
    }

    @Override
    public void processRow(BlockBuilder output, int frameStart, int frameEnd, int currentPosition)
    {
        long time = windowIndex.getLong(timeChannel, currentPosition);
        long gap = windowIndex.getLong(gapChannel, currentPosition) * 1_000;
        if (previous == Long.MIN_VALUE || time - previous > gap) {
            session++;
        }
        previous = time;
        BIGINT.writeLong(output, session);
    }
}
