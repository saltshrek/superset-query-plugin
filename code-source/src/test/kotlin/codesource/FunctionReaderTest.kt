package codesource

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// docs/features/018-function-catalogue.md: Which functions are found
class FunctionReaderTest {
    private val reader = TrinoFunctionReader()
    private val logs = LogCapture()

    @AfterTest
    fun tearDown() = logs.close()

    private fun read(java: String, path: String = "src/main/java/com/example/Functions.java") =
        reader.read(path, java.trimIndent())

    private fun FunctionDefinition.signature() = "$name(${arguments.joinToString { "${it.name} ${it.type}" }}) -> ${returns.type}"

    @Test
    fun `reads java files`() {
        assertTrue(reader.reads("src/main/java/com/example/Functions.java"))
        assertEquals(false, reader.reads("README.md"))
    }

    @Test
    fun `a method annotated as a scalar function, with its description, arguments and result`() {
        val (function) = read(
            """
            package com.example;

            import io.trino.spi.function.Description;
            import io.trino.spi.function.ScalarFunction;
            import io.trino.spi.function.SqlNullable;
            import io.trino.spi.function.SqlType;
            import io.airlift.slice.Slice;

            public final class StringFunctions
            {
                @Description("Similarity of two strings, from 0 to 1")
                @ScalarFunction("levenshtein_ratio")
                @SqlNullable
                @SqlType("double")
                public static Double levenshteinRatio(@SqlType("varchar(x)") Slice left, @SqlNullable @SqlType("varchar(y)") Slice right)
                {
                    return null;
                }
            }
            """
        )

        assertEquals(
            FunctionDefinition(
                name = "levenshtein_ratio",
                kind = FunctionKind.SCALAR,
                aliases = emptyList(),
                description = "Similarity of two strings, from 0 to 1",
                arguments = listOf(
                    FunctionArgument("left", "varchar(x)", nullable = false),
                    FunctionArgument("right", "varchar(y)", nullable = true),
                ),
                returns = FunctionResult("double", nullable = true),
                deterministic = true,
                path = "src/main/java/com/example/Functions.java",
                line = 11,
            ),
            function,
        )
    }

    @Test
    fun `without a name, a function is named after its method in snake case`() {
        val (function) = read(
            """
            class F {
                @ScalarFunction
                @SqlType("bigint")
                public static long countVowelsInText(@SqlType("varchar") Slice text) { return 0; }
            }
            """
        )

        assertEquals("count_vowels_in_text", function.name)
    }

    @Test
    fun `names and aliases are lower case, and aliases sorted`() {
        val (function) = read(
            """
            class F {
                @ScalarFunction(value = "Lev_Ratio", alias = {"LEVENSHTEIN_RATIO", "edit_ratio"})
                @SqlType("double")
                public static double ratio(@SqlType("varchar") Slice a, @SqlType("varchar") Slice b) { return 0; }
            }
            """
        )

        assertEquals("lev_ratio", function.name)
        assertEquals(listOf("edit_ratio", "levenshtein_ratio"), function.aliases)
    }

    @Test
    fun `determinism comes from the annotation`() {
        val (function) = read(
            """
            class F {
                @ScalarFunction(value = "random_token", deterministic = false)
                @SqlType("varchar")
                public static Slice randomToken() { return null; }
            }
            """
        )

        assertEquals(false, function.deterministic)
    }

    @Test
    fun `a class annotated as a scalar function has a signature for each method with a result type`() {
        val functions = read(
            """
            @ScalarFunction("clamp")
            @Description("Limits a value to a range")
            public final class ClampFunction
            {
                private ClampFunction() {}

                @SqlType("bigint")
                public static long clamp(@SqlType("bigint") long value, @SqlType("bigint") long low, @SqlType("bigint") long high) { return 0; }

                @SqlType("double")
                public static double clamp(@SqlType("double") double value, @SqlType("double") double low, @SqlType("double") double high) { return 0; }

                private static long helper(long x) { return x; }
            }
            """
        )

        assertEquals(
            listOf(
                "clamp(value bigint, low bigint, high bigint) -> bigint",
                "clamp(value double, low double, high double) -> double",
            ),
            functions.map { it.signature() },
        )
        assertEquals(listOf("Limits a value to a range", "Limits a value to a range"), functions.map { it.description })
        assertEquals(listOf(7, 10), functions.map { it.line })
    }

    @Test
    fun `a class annotated without a name is named after the class`() {
        val (function) = read(
            """
            @ScalarFunction
            public final class TrimAll
            {
                @SqlType("varchar")
                public static Slice trim(@SqlType("varchar") Slice text) { return text; }
            }
            """
        )

        assertEquals("trim_all", function.name)
    }

    @Test
    fun `a method's description wins over its class's`() {
        val functions = read(
            """
            @Description("Functions over strings")
            public final class StringFunctions
            {
                @ScalarFunction("first_word")
                @Description("The first word of a string")
                @SqlType("varchar")
                public static Slice firstWord(@SqlType("varchar") Slice text) { return text; }

                @ScalarFunction("last_word")
                @SqlType("varchar")
                public static Slice lastWord(@SqlType("varchar") Slice text) { return text; }
            }
            """
        )

        assertEquals(listOf("The first word of a string", "Functions over strings"), functions.map { it.description })
    }

    @Test
    fun `without a description, a function has none`() {
        val (function) = read(
            """
            class F {
                @ScalarFunction("plain")
                @SqlType("bigint")
                public static long plain() { return 0; }
            }
            """
        )

        assertEquals(null, function.description)
    }

    @Test
    fun `parameters without a SQL type aren't arguments`() {
        val (function) = read(
            """
            class F {
                @ScalarFunction("local_day")
                @SqlType("date")
                public static long localDay(ConnectorSession session, @SqlType("timestamp(3)") long timestamp) { return 0; }
            }
            """
        )

        assertEquals(listOf(FunctionArgument("timestamp", "timestamp(3)", nullable = false)), function.arguments)
    }

    @Test
    fun `hidden functions aren't listed`() {
        val functions = read(
            """
            class F {
                @ScalarFunction(value = "internal_helper", hidden = true)
                @SqlType("bigint")
                public static long internalHelper() { return 0; }

                @ScalarFunction("visible")
                @SqlType("bigint")
                public static long visible() { return 0; }
            }
            """
        )

        assertEquals(listOf("visible"), functions.map { it.name })
    }

    @Test
    fun `annotations may be written with their package`() {
        val (function) = read(
            """
            class F {
                @io.trino.spi.function.ScalarFunction("qualified")
                @io.trino.spi.function.Description("Written in full")
                @io.trino.spi.function.SqlType("bigint")
                public static long qualified(@io.trino.spi.function.SqlType("bigint") long x) { return x; }
            }
            """
        )

        assertEquals("qualified(x bigint) -> bigint", function.signature())
        assertEquals("Written in full", function.description)
    }

    @Test
    fun `types are kept as written`() {
        val (function) = read(
            """
            class F {
                @ScalarFunction("first_or_null")
                @TypeParameter("T")
                @SqlNullable
                @SqlType("T")
                public static Object firstOrNull(@SqlType("array(T)") Block array) { return null; }
            }
            """
        )

        assertEquals("first_or_null(array array(T)) -> T", function.signature())
    }

    @Test
    fun `StandardTypes constants are resolved, qualified or imported statically`() {
        val functions = read(
            """
            import io.trino.spi.type.StandardTypes;
            import static io.trino.spi.type.StandardTypes.VARCHAR;

            class F {
                @ScalarFunction("a")
                @SqlType(StandardTypes.BIGINT)
                public static long a(@SqlType(VARCHAR) Slice s, @SqlType(StandardTypes.TIMESTAMP_WITH_TIME_ZONE) long t) { return 0; }
            }
            """
        )

        assertEquals(listOf("a(s varchar, t timestamp with time zone) -> bigint"), functions.map { it.signature() })
    }

    @Test
    fun `StandardTypes imported statically with a wildcard are resolved`() {
        val (function) = read(
            """
            import static io.trino.spi.type.StandardTypes.*;

            class F {
                @ScalarFunction("b")
                @SqlType(DOUBLE)
                public static double b(@SqlType(INTEGER) long n) { return 0; }
            }
            """
        )

        assertEquals("b(n integer) -> double", function.signature())
    }

    @Test
    fun `constants defined in the same file are resolved, and strings joined with plus`() {
        val (function) = read(
            """
            import io.trino.spi.type.StandardTypes;

            class F {
                private static final String NAME = "geo_" + "distance";
                static final String POINT = "row(lat double, lon double)";

                @ScalarFunction(F.NAME)
                @Description("Distance between two points, in " + Units.KM)
                @SqlType("array(" + StandardTypes.DOUBLE + ")")
                public static Block distance(@SqlType(POINT) Block a, @SqlType(POINT) Block b) { return null; }

                static class Units {
                    static final String KM = "kilometres";
                }
            }
            """
        )

        assertEquals("geo_distance(a row(lat double, lon double), b row(lat double, lon double)) -> array(double)", function.signature())
        assertEquals("Distance between two points, in kilometres", function.description)
    }

    @Test
    fun `a function that can't be worked out is left out and logged, and the rest are listed`() {
        val functions = read(
            """
            import static com.example.Names.ELSEWHERE;

            class F {
                @ScalarFunction(ELSEWHERE)
                @SqlType("bigint")
                public static long unknownName() { return 0; }

                @ScalarFunction("unknown_type")
                @SqlType(SomeOtherClass.TYPE)
                public static long unknownType() { return 0; }

                @ScalarFunction("no_result_type")
                public static long noResultType() { return 0; }

                @ScalarFunction("known")
                @SqlType("bigint")
                public static long known() { return 0; }
            }
            """,
            path = "src/Odd.java",
        )

        assertEquals(listOf("known"), functions.map { it.name })
        assertTrue(logs.messages.any { "src/Odd.java:4" in it && "name" in it }, logs.messages.toString())
        assertTrue(logs.messages.any { "src/Odd.java:8" in it && "result type" in it }, logs.messages.toString())
        assertTrue(logs.messages.any { "src/Odd.java:12" in it && "result type" in it }, logs.messages.toString())
    }

    @Test
    fun `a file that isn't Java gives nothing, and is logged`() {
        assertEquals(emptyList(), read("this isn't { java", path = "src/Broken.java"))
        assertTrue(logs.messages.any { "src/Broken.java" in it }, logs.messages.toString())
    }

    @Test
    fun `an aggregation has a signature for each input function, and its output function's result`() {
        val functions = read(
            """
            @AggregationFunction(value = "geometric_mean", alias = "geo_mean")
            @Description("The geometric mean of positive values")
            public final class GeometricMeanAggregation
            {
                private GeometricMeanAggregation() {}

                @InputFunction
                public static void input(@AggregationState LongAndDoubleState state, @SqlType(StandardTypes.DOUBLE) double value) {}

                @InputFunction
                @Description("The geometric mean of positive integers")
                public static void input(@AggregationState LongAndDoubleState state, @SqlType(StandardTypes.BIGINT) long value) {}

                @CombineFunction
                public static void combine(@AggregationState LongAndDoubleState state, @AggregationState LongAndDoubleState other) {}

                @OutputFunction(StandardTypes.DOUBLE)
                public static void output(@AggregationState LongAndDoubleState state, BlockBuilder out) {}
            }
            """
        )

        assertEquals(
            listOf("geometric_mean(value double) -> double", "geometric_mean(value bigint) -> double"),
            functions.map { it.signature() },
        )
        assertEquals(listOf(FunctionKind.AGGREGATE), functions.map { it.kind }.distinct())
        assertEquals(listOf(listOf("geo_mean")), functions.map { it.aliases }.distinct())
        assertEquals(
            listOf("The geometric mean of positive values", "The geometric mean of positive integers"),
            functions.map { it.description },
        )
        assertEquals(listOf(true), functions.map { it.returns.nullable }.distinct())
        assertEquals(listOf(7, 10), functions.map { it.line })
    }

    @Test
    fun `an aggregation without a name is named after its class`() {
        val (function) = read(
            """
            @AggregationFunction
            public final class CountDistinctish
            {
                @InputFunction
                public static void input(@AggregationState S state, @SqlType("bigint") long value) {}

                @OutputFunction("bigint")
                public static void output(@AggregationState S state, BlockBuilder out) {}
            }
            """
        )

        assertEquals("count_distinctish", function.name)
    }

    @Test
    fun `hidden aggregations aren't listed`() {
        val functions = read(
            """
            @AggregationFunction(value = "secret_sum", hidden = true)
            public final class SecretSum
            {
                @InputFunction
                public static void input(@AggregationState S state, @SqlType("bigint") long value) {}

                @OutputFunction("bigint")
                public static void output(@AggregationState S state, BlockBuilder out) {}
            }
            """
        )

        assertEquals(emptyList(), functions)
    }

    @Test
    fun `a window function has a signature for each of its window signatures`() {
        val functions = read(
            """
            @WindowFunctionSignatures({
                @WindowFunctionSignature(name = "bucket_rank", returnType = "bigint"),
                @WindowFunctionSignature(name = "bucket_rank", returnType = "bigint", argumentTypes = {"bigint", "double"}),
            })
            @Description("Rank within equal-sized buckets")
            public class BucketRankFunction
                    extends RankingWindowFunction
            {
            }
            """
        )

        assertEquals(listOf("bucket_rank() -> bigint", "bucket_rank(null bigint, null double) -> bigint"), functions.map { it.signature() })
        assertEquals(listOf(FunctionKind.WINDOW), functions.map { it.kind }.distinct())
        assertEquals(listOf("Rank within equal-sized buckets"), functions.map { it.description }.distinct())
        assertEquals(listOf(2, 3), functions.map { it.line })
    }

    @Test
    fun `a single window signature is read too`() {
        val (function) = read(
            """
            @WindowFunctionSignature(name = "previous_non_null", typeVariable = "T", returnType = "T", argumentTypes = "T")
            public class PreviousNonNullFunction extends ValueWindowFunction {}
            """
        )

        assertEquals("previous_non_null(null T) -> T", function.signature())
    }

    // Whole files, modelled on how Trino's own functions are written.

    private fun example(name: String) = read(
        javaClass.getResource("/function-sources/$name")!!.readText(),
        path = "src/main/java/com/example/udf/$name",
    )

    @Test
    fun `a file of scalar functions`() {
        val functions = example("TextFunctions.java")

        assertEquals(
            listOf(
                "initials(name varchar(x)) -> varchar(x)",
                "mask_email(email varchar) -> varchar",
                "word_count(text varchar) -> bigint",
                "word_count(text varchar, separator varchar) -> bigint",
            ),
            functions.map { it.signature() }.sorted(),
        )
        assertEquals(listOf("mask_email"), functions.filter { it.returns.nullable }.map { it.name })
    }

    @Test
    fun `a file with an aggregation`() {
        val functions = example("CountRepeatsAggregation.java")

        assertEquals(
            listOf("count_repeats(value bigint) -> bigint", "count_repeats(value varchar) -> bigint"),
            functions.map { it.signature() },
        )
        assertEquals(listOf("How many distinct values occur more than once"), functions.map { it.description }.distinct())
    }

    @Test
    fun `a file with a window function`() {
        val functions = example("SessionNumberFunction.java")

        assertEquals(listOf("session_number(null timestamp(3), null bigint) -> bigint"), functions.map { it.signature() })
    }
}
