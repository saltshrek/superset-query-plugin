/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 */
package com.example.udf;

import io.airlift.slice.Slice;
import io.airlift.slice.Slices;
import io.trino.spi.connector.ConnectorSession;
import io.trino.spi.function.Description;
import io.trino.spi.function.LiteralParameters;
import io.trino.spi.function.ScalarFunction;
import io.trino.spi.function.SqlNullable;
import io.trino.spi.function.SqlType;
import io.trino.spi.type.StandardTypes;

import static io.trino.spi.type.StandardTypes.BIGINT;

public final class TextFunctions
{
    private static final String SPACE = " ";

    private TextFunctions() {}

    @Description("The first letter of each word, upper case")
    @ScalarFunction
    @LiteralParameters("x")
    @SqlType("varchar(x)")
    public static Slice initials(@SqlType("varchar(x)") Slice name)
    {
        StringBuilder result = new StringBuilder();
        for (String word : name.toStringUtf8().split(SPACE)) {
            if (!word.isEmpty()) {
                result.append(Character.toUpperCase(word.charAt(0)));
            }
        }
        return Slices.utf8Slice(result.toString());
    }

    @Description("An email address with its local part hidden, or null if it isn't one")
    @ScalarFunction("mask_email")
    @SqlNullable
    @SqlType(StandardTypes.VARCHAR)
    public static Slice maskEmail(ConnectorSession session, @SqlType(StandardTypes.VARCHAR) Slice email)
    {
        String text = email.toStringUtf8();
        int at = text.indexOf('@');
        if (at < 1) {
            return null;
        }
        return Slices.utf8Slice("***" + text.substring(at));
    }

    @Description("How many words a text has, split on spaces")
    @ScalarFunction("word_count")
    @SqlType(BIGINT)
    public static long wordCount(@SqlType(StandardTypes.VARCHAR) Slice text)
    {
        return wordCount(text, Slices.utf8Slice(SPACE));
    }

    @Description("How many words a text has, split on a separator")
    @ScalarFunction("word_count")
    @SqlType(BIGINT)
    public static long wordCount(@SqlType(StandardTypes.VARCHAR) Slice text, @SqlType(StandardTypes.VARCHAR) Slice separator)
    {
        String trimmed = text.toStringUtf8().trim();
        return trimmed.isEmpty() ? 0 : trimmed.split(java.util.regex.Pattern.quote(separator.toStringUtf8())).length;
    }

    @ScalarFunction(value = "text_functions_version", hidden = true)
    @SqlType(StandardTypes.VARCHAR)
    public static Slice version()
    {
        return Slices.utf8Slice("1");
    }
}
