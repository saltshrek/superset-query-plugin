package com.example.trino.udf;

import io.trino.spi.function.Description;
import io.trino.spi.function.ValueWindowFunction;
import io.trino.spi.function.WindowFunctionSignature;

import java.util.List;

import static io.trino.spi.type.BigintType.BIGINT;

@WindowFunctionSignature(name = "session_number", returnType = "bigint", argumentTypes = {"timestamp(3)", "bigint"})
@Description("Numbers a customer's sessions in time order, starting a new one when the gap from the previous row is over the given seconds")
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
    public void processRow(io.trino.spi.block.BlockBuilder output, int frameStart, int frameEnd, int currentPosition)
    {
        long time = windowIndex.getLong(timeChannel, currentPosition);
        long gapMillis = windowIndex.getLong(gapChannel, currentPosition) * 1_000;
        if (previous == Long.MIN_VALUE || time - previous > gapMillis) {
            session++;
        }
        previous = time;
        BIGINT.writeLong(output, session);
    }
}
