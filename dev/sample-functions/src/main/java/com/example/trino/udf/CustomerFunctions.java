package com.example.trino.udf;

import io.airlift.slice.Slice;
import io.airlift.slice.Slices;
import io.trino.spi.function.Description;
import io.trino.spi.function.LiteralParameters;
import io.trino.spi.function.ScalarFunction;
import io.trino.spi.function.SqlNullable;
import io.trino.spi.function.SqlType;
import io.trino.spi.type.StandardTypes;

import java.util.Locale;

public final class CustomerFunctions
{
    private CustomerFunctions() {}

    @Description("An email address trimmed and lower-cased, so the same customer's addresses match")
    @ScalarFunction("normalize_email")
    @LiteralParameters("x")
    @SqlType("varchar(x)")
    public static Slice normalizeEmail(@SqlType("varchar(x)") Slice email)
    {
        return Slices.utf8Slice(email.toStringUtf8().trim().toLowerCase(Locale.ROOT));
    }

    @Description("The band a customer's total spend falls in: 'low', 'mid' or 'high'")
    @ScalarFunction("spend_band")
    @SqlType(StandardTypes.VARCHAR)
    public static Slice spendBand(@SqlType(StandardTypes.DOUBLE) double spend)
    {
        return spendBand(spend, 100, 1000);
    }

    @Description("The band a customer's total spend falls in, with the given thresholds; null when they're the wrong way round")
    @ScalarFunction("spend_band")
    @SqlNullable
    @SqlType(StandardTypes.VARCHAR)
    public static Slice spendBand(
            @SqlType(StandardTypes.DOUBLE) double spend,
            @SqlType(StandardTypes.DOUBLE) double low,
            @SqlType(StandardTypes.DOUBLE) double high)
    {
        if (low > high) {
            return null;
        }
        return Slices.utf8Slice(spend < low ? "low" : spend < high ? "mid" : "high");
    }
}
