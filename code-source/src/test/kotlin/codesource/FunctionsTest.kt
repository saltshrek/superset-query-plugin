package codesource

import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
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

// docs/features/018-function-catalogue.md
// docs/api.md: GET /api/v1/functions
class FunctionsTest {
    private val cleanup = mutableListOf<AutoCloseable>()

    @AfterTest
    fun tearDown() = cleanup.asReversed().forEach { it.close() }

    private fun fixture() = FixtureRepo().also { cleanup += it }

    private fun tempDir() = Files.createTempDirectory("functions").toFile().also { dir -> cleanup += AutoCloseable { dir.deleteRecursively() } }

    /** The examples repository, which the tree serves. */
    private val examples = fixture().apply { commit(mapOf("orders.sql" to "select 1")) }

    private fun tree() = GitCodeSource(examples.url, null, File(tempDir(), "repo.git")).also { cleanup += it }

    private fun functionSource(repo: FixtureRepo, link: String? = null, position: Int = 0) = FunctionSourceConfig(
        url = repo.url, ref = null, credentials = null, link = link,
        label = "sources[$position] (${repo.url})", names = CredentialNames.prefixed("sources[$position].credentials.", url = "url"),
    )

    private fun catalogue(vararg sources: FunctionSourceConfig) =
        FunctionCatalogue(sources.toList(), tempDir()).also { cleanup += it }

    private fun serving(functions: FunctionCatalogue, block: suspend ApplicationTestBuilder.() -> Unit) = testApplication {
        application { module(tree(), functions) }
        block()
    }

    private suspend fun HttpResponse.json(): JsonObject = Json.parseToJsonElement(bodyAsText()).jsonObject

    private suspend fun ApplicationTestBuilder.functions(): List<JsonObject> {
        val response = client.get("/api/v1/functions")
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        return response.json()["functions"]!!.jsonArray.map { it.jsonObject }
    }

    private val JsonElement.text get() = jsonPrimitive.content

    /** Each function as `name kind (types) -> type`, one per signature. */
    private suspend fun ApplicationTestBuilder.signatures(): List<String> = functions().flatMap { function ->
        function["signatures"]!!.jsonArray.map { signature ->
            val arguments = signature.jsonObject["arguments"]!!.jsonArray.joinToString { it.jsonObject["type"]!!.text }
            "${function["name"]!!.text} ${function["kind"]!!.text} ($arguments) -> ${signature.jsonObject["returns"]!!.jsonObject["type"]!!.text}"
        }
    }

    private fun scalar(name: String, argumentType: String = "bigint", description: String? = null) = """
        @ScalarFunction("$name")
        ${description?.let { "@Description(\"$it\")" } ?: ""}
        @SqlType("bigint")
        public static long f(@SqlType("$argumentType") long x) { return x; }
    """

    private fun javaClass(vararg members: String) = "public final class F\n{\n${members.joinToString("\n")}\n}\n"

    @Test
    fun `with no function sources the catalogue is empty`() {
        serving(FunctionCatalogue.empty()) {
            assertEquals(HttpStatusCode.OK, client.post("/refresh").status)
            assertEquals(emptyList(), functions())
        }
    }

    @Test
    fun `not ready until the tree has loaded and every function source has been tried`() {
        val udfs = fixture().apply { commit(mapOf("F.java" to javaClass(scalar("a")))) }

        serving(catalogue(functionSource(udfs))) {
            val response = client.get("/api/v1/functions")
            assertEquals(HttpStatusCode.ServiceUnavailable, response.status)
            assertEquals("not_ready", response.json()["error"]!!.jsonObject["code"]!!.text)

            client.post("/refresh")
            assertEquals(listOf("a"), functions().map { it["name"]!!.text })
        }
    }

    @Test
    fun `a function is described as the API says`() {
        val udfs = fixture()
        val commit = udfs.commit(
            mapOf(
                "src/main/java/com/example/StringFunctions.java" to """
                    package com.example;

                    public final class StringFunctions
                    {
                        @Description("Similarity of two strings, from 0 to 1")
                        @ScalarFunction(value = "levenshtein_ratio", alias = "lev_ratio")
                        @SqlNullable
                        @SqlType("double")
                        public static Double ratio(@SqlType("varchar(x)") Slice left, @SqlType("varchar(y)") Slice right) { return null; }
                    }
                """.trimIndent(),
            )
        )

        serving(catalogue(functionSource(udfs, link = "https://git.example.com/udfs/blob/{commit}/{path}#L{line}"))) {
            client.post("/refresh")

            assertEquals(
                Json.parseToJsonElement(
                    """
                    {
                      "name": "levenshtein_ratio",
                      "engine": "trino",
                      "schema": null,
                      "package": null,
                      "kind": "scalar",
                      "aliases": ["lev_ratio"],
                      "description": "Similarity of two strings, from 0 to 1",
                      "signatures": [
                        {
                          "arguments": [
                            { "name": "left", "type": "varchar(x)", "nullable": false, "optional": false },
                            { "name": "right", "type": "varchar(y)", "nullable": false, "optional": false }
                          ],
                          "returns": { "type": "double", "nullable": true },
                          "deterministic": true,
                          "description": "Similarity of two strings, from 0 to 1",
                          "link": "https://git.example.com/udfs/blob/${commit.name}/src/main/java/com/example/StringFunctions.java#L5"
                        }
                      ]
                    }
                    """
                ),
                functions().single(),
            )
        }
    }

    @Test
    fun `without a link template a signature has no link`() {
        val udfs = fixture().apply { commit(mapOf("F.java" to javaClass(scalar("a")))) }

        serving(catalogue(functionSource(udfs))) {
            client.post("/refresh")

            val signature = functions().single()["signatures"]!!.jsonArray.single().jsonObject
            assertEquals("null", signature["link"].toString())
        }
    }

    @Test
    fun `links encode paths`() {
        val udfs = fixture().apply { commit(mapOf("my udfs/Fünf.java" to javaClass(scalar("a")))) }

        serving(catalogue(functionSource(udfs, link = "https://example.com/{path}#L{line}"))) {
            client.post("/refresh")

            val signature = functions().single()["signatures"]!!.jsonArray.single().jsonObject
            assertEquals("https://example.com/my%20udfs/F%C3%BCnf.java#L4", signature["link"]!!.text)
        }
    }

    @Test
    fun `overloads in one file or several are one function, with signatures in path then line order`() {
        val udfs = fixture().apply {
            commit(
                mapOf(
                    "b/More.java" to javaClass(scalar("clamp", "double")),
                    "a/Clamp.java" to javaClass(scalar("clamp", "bigint"), scalar("clamp", "integer")),
                )
            )
        }

        serving(catalogue(functionSource(udfs))) {
            client.post("/refresh")

            assertEquals(
                listOf("clamp scalar (bigint) -> bigint", "clamp scalar (integer) -> bigint", "clamp scalar (double) -> bigint"),
                signatures(),
            )
        }
    }

    @Test
    fun `a function's description is its first signature's that has one`() {
        val udfs = fixture().apply {
            commit(mapOf("F.java" to javaClass(scalar("a", "bigint"), scalar("a", "double", "Second"), scalar("a", "real", "Third"))))
        }

        serving(catalogue(functionSource(udfs))) {
            client.post("/refresh")

            val function = functions().single()
            assertEquals("Second", function["description"]!!.text)
            assertEquals(
                listOf("null", "\"Second\"", "\"Third\""),
                function["signatures"]!!.jsonArray.map { it.jsonObject["description"].toString() },
            )
        }
    }

    @Test
    fun `functions are ordered by name, then by kind`() {
        val udfs = fixture().apply {
            commit(
                mapOf(
                    "F.java" to javaClass(scalar("zeta"), scalar("alpha"), scalar("mode")),
                    "Mode.java" to """
                        @AggregationFunction("mode")
                        public final class Mode
                        {
                            @InputFunction
                            public static void input(@AggregationState S state, @SqlType("bigint") long value) {}

                            @OutputFunction("bigint")
                            public static void output(@AggregationState S state, BlockBuilder out) {}
                        }
                    """.trimIndent(),
                )
            )
        }

        serving(catalogue(functionSource(udfs))) {
            client.post("/refresh")

            assertEquals(
                listOf("alpha scalar", "mode scalar", "mode aggregate", "zeta scalar"),
                functions().map { "${it["name"]!!.text} ${it["kind"]!!.text}" },
            )
        }
    }

    @Test
    fun `functions from several sources are listed together, signatures in the sources' order`() {
        val first = fixture().apply { commit(mapOf("Z.java" to javaClass(scalar("shared", "bigint"), scalar("only_first")))) }
        val second = fixture().apply { commit(mapOf("A.java" to javaClass(scalar("shared", "double"), scalar("only_second")))) }

        serving(catalogue(functionSource(first, position = 0), functionSource(second, position = 1))) {
            client.post("/refresh")

            assertEquals(
                listOf(
                    "only_first scalar (bigint) -> bigint",
                    "only_second scalar (bigint) -> bigint",
                    "shared scalar (bigint) -> bigint",
                    "shared scalar (double) -> bigint",
                ),
                signatures(),
            )
        }
    }

    @Test
    fun `only files the reader reads are read`() {
        val udfs = fixture().apply {
            commit(mapOf("F.java" to javaClass(scalar("a")), "README.md" to javaClass(scalar("not_java")), "notes.txt" to "hello"))
        }

        serving(catalogue(functionSource(udfs))) {
            client.post("/refresh")

            assertEquals(listOf("a"), functions().map { it["name"]!!.text })
        }
    }

    @Test
    fun `nothing in the response says where a function came from, except its link`() {
        val udfs = fixture().apply { commit(mapOf("src/main/java/com/example/F.java" to javaClass(scalar("a", description = "Adds")))) }

        serving(catalogue(functionSource(udfs))) {
            client.post("/refresh")

            val body = client.get("/api/v1/functions").bodyAsText()
            assertFalse(".java" in body, body)
            assertFalse("com/example" in body, body)
            assertFalse(udfs.url in body, body)
        }
    }

    @Test
    fun `changes to a source show after a refresh`() {
        val udfs = fixture().apply { commit(mapOf("F.java" to javaClass(scalar("before")))) }

        serving(catalogue(functionSource(udfs))) {
            client.post("/refresh")
            assertEquals(listOf("before"), functions().map { it["name"]!!.text })

            udfs.commit(mapOf("F.java" to javaClass(scalar("after"))))
            assertEquals(HttpStatusCode.OK, client.post("/refresh").status)
            assertEquals(listOf("after"), functions().map { it["name"]!!.text })
        }
    }

    @Test
    fun `a source that fails keeps what it last loaded, and refresh names it`() {
        val failing = FixtureRepo().apply { commit(mapOf("F.java" to javaClass(scalar("kept")))) }
        val other = fixture().apply { commit(mapOf("F.java" to javaClass(scalar("other_before")))) }

        serving(catalogue(functionSource(failing, position = 0), functionSource(other, position = 1))) {
            client.post("/refresh")

            val failingUrl = failing.url
            failing.close() // the remote is gone
            other.commit(mapOf("F.java" to javaClass(scalar("other_after"))))
            val response = client.post("/refresh")

            assertEquals(HttpStatusCode.ServiceUnavailable, response.status)
            assertEquals("refresh_failed", response.json()["error"]!!.jsonObject["code"]!!.text)
            assertContains(response.json()["error"]!!.jsonObject["message"]!!.text, "sources[0] ($failingUrl)")
            assertEquals(listOf("kept", "other_after"), functions().map { it["name"]!!.text })
            assertEquals(HttpStatusCode.OK, client.get("/api/v1/tree").status)
        }
    }

    @Test
    fun `a source that never loads contributes nothing, and doesn't keep the catalogue from being ready`() {
        val missing = File(tempDir(), "nowhere.git")
        val gone = FunctionSourceConfig(
            missing.toURI().toString(), null, null, null, "sources[0] (nowhere)", CredentialNames.prefixed("x.", url = "url"),
        )
        val other = fixture().apply { commit(mapOf("F.java" to javaClass(scalar("other")))) }

        serving(catalogue(gone, functionSource(other, position = 1))) {
            val response = client.post("/refresh")
            assertEquals(HttpStatusCode.ServiceUnavailable, response.status)
            assertContains(response.json()["error"]!!.jsonObject["message"]!!.text, "sources[0] (nowhere)")

            assertEquals(listOf("other"), functions().map { it["name"]!!.text })
        }
    }

    @Test
    fun `the tree's failures and the sources' are reported together`() {
        val udfs = FixtureRepo().apply { commit(mapOf("F.java" to javaClass(scalar("a")))) }
        val functions = catalogue(functionSource(udfs))
        val tree = GitCodeSource(File(tempDir(), "no-examples.git").toURI().toString(), null, File(tempDir(), "repo.git"))
            .also { cleanup += it }
        udfs.close()

        testApplication {
            application { module(tree, functions) }

            val message = client.post("/refresh").json()["error"]!!.jsonObject["message"]!!.text
            val (treePart, sourcePart) = message.removePrefix("Refresh failed: ").split("; ", limit = 2)
            assertFalse(treePart.isBlank() || "function source" in treePart, message)
            assertContains(sourcePart, "function source sources[0]")
        }
    }
}
