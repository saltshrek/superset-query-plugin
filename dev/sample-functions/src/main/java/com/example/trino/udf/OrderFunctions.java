package com.example.trino.udf;

import io.airlift.slice.Slice;
import io.airlift.slice.Slices;
import io.trino.spi.function.Description;
import io.trino.spi.function.ScalarFunction;
import io.trino.spi.function.SqlNullable;
import io.trino.spi.function.SqlType;
import io.trino.spi.type.StandardTypes;

import java.time.LocalDate;

public final class OrderFunctions
{
    // Our financial year starts in April.
    private static final int FIRST_MONTH = 4;

    private OrderFunctions() {}

    @Description("Profit as a share of revenue, from 0 to 1; null when there's no revenue")
    @ScalarFunction("order_margin")
    @SqlNullable
    @SqlType(StandardTypes.DOUBLE)
    public static Double orderMargin(@SqlType(StandardTypes.DOUBLE) double revenue, @SqlType(StandardTypes.DOUBLE) double cost)
    {
        return revenue == 0 ? null : (revenue - cost) / revenue;
    }

    @Description("The financial quarter a date falls in, such as 'FY25 Q1'. The financial year starts in April")
    @ScalarFunction(value = "fiscal_quarter", alias = "fy_quarter")
    @SqlType(StandardTypes.VARCHAR)
    public static Slice fiscalQuarter(@SqlType(StandardTypes.DATE) long date)
    {
        LocalDate day = LocalDate.ofEpochDay(date);
        int shifted = (day.getMonthValue() - FIRST_MONTH + 12) % 12;
        int year = day.getMonthValue() >= FIRST_MONTH ? day.getYear() + 1 : day.getYear();
        return Slices.utf8Slice("FY%02d Q%d".formatted(year % 100, shifted / 3 + 1));
    }

    @ScalarFunction(value = "order_functions_version", hidden = true)
    @SqlType(StandardTypes.VARCHAR)
    public static Slice version()
    {
        return Slices.utf8Slice("1.4.0");
    }
}
