package codesource

import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

// docs/features/021-hide-functions.md
class HiddenFunctionsTest {
    private val cleanup = mutableListOf<AutoCloseable>()

    @AfterTest
    fun tearDown() = cleanup.asReversed().forEach { it.close() }

    private fun fixture() = FixtureRepo().also { cleanup += it }

    private fun tempDir() = Files.createTempDirectory("functions").toFile().also { dir -> cleanup += AutoCloseable { dir.deleteRecursively() } }

    private val examples = fixture().apply { commit(mapOf("orders.sql" to "select 1")) }

    private val trino = fixture().apply {
        commit(
            mapOf(
                "StringFunctions.java" to """
                    public final class StringFunctions
                    {
                        @ScalarFunction(value = "levenshtein_ratio", alias = "lev_ratio")
                        @SqlType("double")
                        public static double levenshteinRatio(@SqlType("varchar") Slice left, @SqlType("varchar") Slice right) { return 0; }

                        @ScalarFunction("old_haversine")
                        @SqlType("double")
                        public static double oldHaversine(@SqlType("double") double a) { return a; }
                    }
                """.trimIndent(),
            )
        )
    }

    private val oracle = fixture().apply {
        commit(
            mapOf(
                "changes/001-str-utils.sql" to packageSpec(
                    "analytics.str_utils",
                    "reverse_str (s IN VARCHAR2) RETURN VARCHAR2",
                    "reverse_str (s IN VARCHAR2, n IN NUMBER) RETURN VARCHAR2",
                    "pad_str (s IN VARCHAR2) RETURN VARCHAR2",
                ),
                "changes/002-legacy-utils.sql" to packageSpec("analytics.legacy_utils", "old_total (n IN NUMBER) RETURN NUMBER"),
                "changes/003-legacy-fn.sql" to standalone("analytics.legacy_fn"),
                "changes/004-old-fn.sql" to standalone("old_fn"),
            )
        )
    }

    /** Another Oracle source, defining a package the first does too. */
    private val moreOracle = fixture().apply {
        commit(mapOf("legacy-utils.sql" to packageSpec("analytics.legacy_utils", "old_average (n IN NUMBER) RETURN NUMBER")))
    }

    private val everything = listOf(
        "oracle old_fn",
        "oracle analytics.legacy_fn",
        "oracle analytics.legacy_utils.old_average",
        "oracle analytics.legacy_utils.old_total",
        "oracle analytics.str_utils.pad_str",
        "oracle analytics.str_utils.reverse_str",
        "trino levenshtein_ratio",
        "trino old_haversine",
    )

    private fun standalone(name: String) = "CREATE OR REPLACE FUNCTION $name RETURN NUMBER IS BEGIN RETURN NULL; END;\n/\n"

    private fun packageSpec(name: String, vararg functions: String) =
        "CREATE OR REPLACE PACKAGE $name AS\n${functions.joinToString("") { "  FUNCTION $it;\n" }}END;\n/\n"

    /**
     * Serves the fixture sources, configured as an operator would: a function
     * sources file with [hide] (JSON) at its top level, when it's given.
     */
    private fun serving(hide: String?, block: suspend ApplicationTestBuilder.() -> Unit) {
        val file = File(tempDir(), "function-sources.json").apply {
            writeText(
                """
                { "sources": [
                    { "url": "${trino.url}" },
                    { "url": "${oracle.url}", "engine": "oracle" },
                    { "url": "${moreOracle.url}", "engine": "oracle" }
                  ]
                  ${hide?.let { ""","hide": $it""" } ?: ""}
                }
                """.trimIndent()
            )
        }
        val config = Config.fromEnv(mapOf("REPO_URL" to examples.url, "FUNCTION_SOURCES_FILE" to file.path))
        val tree = GitCodeSource(examples.url, null, File(tempDir(), "repo.git")).also { cleanup += it }
        val functions = FunctionCatalogue(config.functionSources, tempDir(), config.hiddenFunctions).also { cleanup += it }
        testApplication {
            application { module(tree, functions) }
            assertEquals(HttpStatusCode.OK, client.post("/refresh").status)
            block()
        }
    }

    private suspend fun ApplicationTestBuilder.functions(): List<JsonObject> {
        val response = client.get("/api/v1/functions")
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        return Json.parseToJsonElement(response.bodyAsText()).jsonObject["functions"]!!.jsonArray.map { it.jsonObject }
    }

    private val JsonElement.text get() = jsonPrimitive.content

    private fun JsonObject.textOrNull(name: String) = this[name].takeIf { it !is JsonNull }?.text

    /** Each function as `engine schema.package.name`, leaving out what's null. */
    private suspend fun ApplicationTestBuilder.names(): List<String> = functions().map { function ->
        val qualified = listOfNotNull(function.textOrNull("schema"), function.textOrNull("package"), function["name"]!!.text)
        "${function["engine"]!!.text} ${qualified.joinToString(".")}"
    }

    @Test
    fun `with no hide, the catalogue is as before`() {
        serving(hide = null) {
            assertEquals(everything, names())
        }
    }

    @Test
    fun `a function's path hides it, with all its overloads and aliases`() {
        serving(hide = """["trino/levenshtein_ratio", "oracle/analytics.str_utils/reverse_str"]""") {
            assertEquals(everything - "trino levenshtein_ratio" - "oracle analytics.str_utils.reverse_str", names())
            assertFalse(functions().any { function -> function["aliases"]!!.jsonArray.any { it.text == "lev_ratio" } })
        }
    }

    @Test
    fun `an alias alone hides nothing`() {
        serving(hide = """["trino/lev_ratio"]""") {
            assertEquals(everything, names())
        }
    }

    @Test
    fun `a standalone function's path is its name, with its schema when it has one`() {
        serving(hide = """["oracle/analytics.legacy_fn", "oracle/old_fn"]""") {
            assertEquals(everything - "oracle analytics.legacy_fn" - "oracle old_fn", names())
        }
    }

    @Test
    fun `a package's path hides every function in it`() {
        serving(hide = """["oracle/analytics.str_utils"]""") {
            assertEquals(everything - "oracle analytics.str_utils.pad_str" - "oracle analytics.str_utils.reverse_str", names())
        }
    }

    @Test
    fun `an engine's path hides every function on that engine`() {
        serving(hide = """["oracle"]""") {
            assertEquals(listOf("trino levenshtein_ratio", "trino old_haversine"), names())
        }
    }

    @Test
    fun `paths match ignoring case`() {
        serving(hide = """["ORACLE/Analytics.Str_Utils/REVERSE_STR", "Trino/Old_Haversine"]""") {
            assertEquals(everything - "oracle analytics.str_utils.reverse_str" - "trino old_haversine", names())
        }
    }

    @Test
    fun `paths match whole segments only`() {
        serving(hide = """["oracle/analytics.str", "oracle/analytics", "trino/levenshtein", "oracle/analytics.str_utils/reverse"]""") {
            assertEquals(everything, names())
        }
    }

    @Test
    fun `hidden functions are hidden whichever source defines them`() {
        serving(hide = """["oracle/analytics.legacy_utils"]""") {
            assertEquals(everything - "oracle analytics.legacy_utils.old_average" - "oracle analytics.legacy_utils.old_total", names())
        }
    }

    @Test
    fun `a path that hides nothing is logged after a refresh, and nothing else changes`() {
        LogCapture().use { log ->
            serving(hide = """["oracle/analytics.nothing_here", "oracle/old_fn"]""") {
                assertEquals(everything - "oracle old_fn", names())
                assertEquals(1, log.messages.count { "hide[0] ('oracle/analytics.nothing_here')" in it }, log.messages.toString())
                assertFalse(log.messages.any { "hide[1]" in it }, log.messages.toString())

                assertEquals(HttpStatusCode.OK, client.post("/refresh").status)
                assertEquals(2, log.messages.count { "hide[0] ('oracle/analytics.nothing_here')" in it })
                assertContains(log.messages.first { "hide[0]" in it }, "hides no function")
            }
        }
    }
}
