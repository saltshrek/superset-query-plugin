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
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.nio.file.Files
import java.time.Instant
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

// docs/features/020-oracle-functions.md
// docs/api.md: GET /api/v1/functions
class OracleFunctionsTest {
    private val cleanup = mutableListOf<AutoCloseable>()

    @AfterTest
    fun tearDown() = cleanup.asReversed().forEach { it.close() }

    private fun fixture() = FixtureRepo().also { cleanup += it }

    private fun tempDir() = Files.createTempDirectory("functions").toFile().also { dir -> cleanup += AutoCloseable { dir.deleteRecursively() } }

    private val examples = fixture().apply { commit(mapOf("orders.sql" to "select 1")) }

    private fun tree() = GitCodeSource(examples.url, null, File(tempDir(), "repo.git")).also { cleanup += it }

    private fun source(
        repo: FixtureRepo,
        engine: Engine = Engine.ORACLE,
        path: String? = null,
        link: String? = null,
        position: Int = 0,
    ) = FunctionSourceConfig(
        url = repo.url, ref = null, credentials = null, link = link,
        label = "sources[$position] (${repo.url})", names = CredentialNames.prefixed("sources[$position].credentials.", url = "url"),
        engine = engine, path = path,
    )

    private fun serving(vararg sources: FunctionSourceConfig, block: suspend ApplicationTestBuilder.() -> Unit) {
        val functions = FunctionCatalogue(sources.toList(), tempDir()).also { cleanup += it }
        testApplication {
            application { module(tree(), functions) }
            block()
        }
    }

    private suspend fun HttpResponse.json(): JsonObject = Json.parseToJsonElement(bodyAsText()).jsonObject

    private suspend fun ApplicationTestBuilder.functions(): List<JsonObject> {
        val response = client.get("/api/v1/functions")
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        return response.json()["functions"]!!.jsonArray.map { it.jsonObject }
    }

    private val JsonElement.text get() = jsonPrimitive.content

    private fun JsonObject.textOrNull(name: String) = this[name].takeIf { it !is JsonNull }?.text

    /** Each function as `engine schema.package.name`, leaving out what's null. */
    private suspend fun ApplicationTestBuilder.names(): List<String> = functions().map { function ->
        val qualified = listOfNotNull(function.textOrNull("schema"), function.textOrNull("package"), function["name"]!!.text)
        "${function["engine"]!!.text} ${qualified.joinToString(".")}"
    }

    private fun standalone(name: String, returns: String = "NUMBER") =
        "CREATE OR REPLACE FUNCTION $name RETURN $returns IS BEGIN RETURN NULL; END;\n/\n"

    private fun packageSpec(name: String, vararg functions: String) =
        "CREATE OR REPLACE PACKAGE $name AS\n${functions.joinToString("") { "  FUNCTION $it;\n" }}END;\n/\n"

    private val trinoClass = """
        public final class F
        {
            @ScalarFunction("from_trino")
            @SqlType("bigint")
            public static long f(@SqlType("bigint") long x) { return x; }
        }
    """.trimIndent()

    @Test
    fun `a source without an engine is Trino's, and its functions say so`() {
        val udfs = fixture().apply { commit(mapOf("F.java" to trinoClass)) }

        serving(source(udfs, engine = Engine.TRINO)) {
            client.post("/refresh")

            val function = functions().single()
            assertEquals("trino", function["engine"]!!.text)
            assertEquals(JsonNull, function["schema"])
            assertEquals(JsonNull, function["package"])
            val argument = function["signatures"]!!.jsonArray.single().jsonObject["arguments"]!!.jsonArray.single().jsonObject
            assertEquals("false", argument["optional"].toString())
        }
    }

    @Test
    fun `an Oracle function is described as the API says`() {
        val db = fixture()
        val commit = db.commit(
            mapOf(
                "db/changelog/str_utils.sql" to """
                    --liquibase formatted sql

                    --changeset dba:1
                    CREATE OR REPLACE PACKAGE analytics.str_utils AS
                      FUNCTION reverse_str (s IN VARCHAR2, n NUMBER DEFAULT 1) RETURN VARCHAR2 DETERMINISTIC;
                    END str_utils;
                    /
                    --rollback DROP PACKAGE analytics.str_utils;
                """.trimIndent(),
            )
        )

        serving(source(db, path = "db/changelog", link = "https://git.example.com/db/blob/{commit}/{path}#L{line}")) {
            client.post("/refresh")

            assertEquals(
                Json.parseToJsonElement(
                    """
                    {
                      "name": "reverse_str",
                      "engine": "oracle",
                      "schema": "analytics",
                      "package": "str_utils",
                      "kind": "scalar",
                      "aliases": [],
                      "description": null,
                      "signatures": [
                        {
                          "arguments": [
                            { "name": "s", "type": "VARCHAR2", "nullable": true, "optional": false },
                            { "name": "n", "type": "NUMBER", "nullable": true, "optional": true }
                          ],
                          "returns": { "type": "VARCHAR2", "nullable": true },
                          "deterministic": true,
                          "description": null,
                          "link": "https://git.example.com/db/blob/${commit.name}/db/changelog/str_utils.sql#L5"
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
    fun `standalone functions and package functions are read from files of any name, only under path`() {
        val db = fixture().apply {
            commit(
                mapOf(
                    "db/changelog/001-functions.sql" to standalone("analytics.a"),
                    "db/changelog/plsql/utils.pks" to packageSpec("analytics.utils", "b RETURN NUMBER"),
                    "db/changelog/plsql/extra.fnc" to standalone("analytics.c"),
                    "db/changelog/NOTES" to standalone("analytics.d"),
                    "db/scratch/old.sql" to standalone("analytics.outside"),
                    "README.md" to standalone("analytics.readme"),
                )
            )
        }

        serving(source(db, path = "db/changelog")) {
            client.post("/refresh")

            assertEquals(
                listOf("oracle analytics.a", "oracle analytics.c", "oracle analytics.d", "oracle analytics.utils.b"),
                names(),
            )
        }
    }

    @Test
    fun `path applies to Trino sources too`() {
        val udfs = fixture().apply {
            commit(mapOf("plugin/src/F.java" to trinoClass, "other/G.java" to trinoClass.replace("from_trino", "outside")))
        }

        serving(source(udfs, engine = Engine.TRINO, path = "plugin")) {
            client.post("/refresh")

            assertEquals(listOf("trino from_trino"), names())
        }
    }

    @Test
    fun `functions are ordered by engine, then schema, then package, nulls first, then name`() {
        val db = fixture().apply {
            commit(
                mapOf(
                    "a.sql" to standalone("zeta.f") + standalone("alpha.z") + standalone("no_schema") +
                        packageSpec("alpha.pkg", "a RETURN NUMBER") + packageSpec("loose", "m RETURN NUMBER"),
                )
            )
        }
        val udfs = fixture().apply { commit(mapOf("F.java" to trinoClass.replace("from_trino", "aaa"))) }

        serving(source(udfs, engine = Engine.TRINO, position = 0), source(db, position = 1)) {
            client.post("/refresh")

            assertEquals(
                listOf(
                    "oracle no_schema",
                    "oracle loose.m",
                    "oracle alpha.z",
                    "oracle alpha.pkg.a",
                    "oracle zeta.f",
                    "trino aaa",
                ),
                names(),
            )
        }
    }

    @Test
    fun `overloads in a package are one function with several signatures`() {
        val db = fixture().apply {
            commit(mapOf("p.pks" to packageSpec("analytics.dates", "fq (d DATE) RETURN NUMBER", "fq (d DATE, start_month NUMBER) RETURN NUMBER")))
        }

        serving(source(db)) {
            client.post("/refresh")

            val function = functions().single()
            assertEquals(2, function["signatures"]!!.jsonArray.size)
        }
    }

    @Test
    fun `functions merge only when their engine, schema and package match too`() {
        val db = fixture().apply {
            commit(
                mapOf(
                    "a.sql" to standalone("analytics.f") + standalone("reporting.f") + standalone("from_trino") +
                        packageSpec("analytics.p", "f RETURN NUMBER"),
                )
            )
        }
        val udfs = fixture().apply { commit(mapOf("F.java" to trinoClass)) }

        serving(source(db, position = 0), source(udfs, engine = Engine.TRINO, position = 1)) {
            client.post("/refresh")

            assertEquals(
                listOf("oracle from_trino", "oracle analytics.f", "oracle analytics.p.f", "oracle reporting.f", "trino from_trino"),
                names(),
            )
        }
    }

    @Test
    fun `of a function defined more than once, only the newest is listed`() {
        val db = fixture()
        val earlier = Instant.parse("2026-01-01T00:00:00Z")
        val later = Instant.parse("2026-02-01T00:00:00Z")
        val v1 = mapOf("001.sql" to standalone("analytics.f", "NUMBER") + standalone("analytics.f", "VARCHAR2"))
        db.commit(v1, committed = earlier)
        db.commit(v1 + ("002.sql" to standalone("analytics.f", "DATE")), committed = later)

        serving(source(db)) {
            client.post("/refresh")

            // 002.sql changed last.
            assertEquals(listOf("DATE"), returnTypes())

            db.commit(
                mapOf(
                    "001.sql" to standalone("analytics.f", "NUMBER") + standalone("analytics.f", "VARCHAR2") + "-- touched\n",
                    "002.sql" to standalone("analytics.f", "DATE"),
                ),
                committed = later.plusSeconds(60),
            )
            client.post("/refresh")

            // 001.sql changed last, and its later definition wins.
            assertEquals(listOf("VARCHAR2"), returnTypes())
        }
    }

    @Test
    fun `a package's specification is replaced whole by a newer one`() {
        val db = fixture()
        val old = mapOf("old/p.pks" to packageSpec("analytics.p", "kept RETURN NUMBER", "dropped RETURN NUMBER"))
        db.commit(old, committed = Instant.parse("2026-01-01T00:00:00Z"))
        db.commit(old + ("new/p.pks" to packageSpec("analytics.p", "kept RETURN DATE")), committed = Instant.parse("2026-02-01T00:00:00Z"))

        serving(source(db)) {
            client.post("/refresh")

            assertEquals(listOf("oracle analytics.p.kept"), names())
            assertEquals(listOf("DATE"), returnTypes())
        }
    }

    private suspend fun ApplicationTestBuilder.returnTypes() = functions().flatMap { function ->
        function["signatures"]!!.jsonArray.map { it.jsonObject["returns"]!!.jsonObject["type"]!!.text }
    }

    @Test
    fun `a path that isn't in the source fails it as other failures do`() {
        val db = fixture().apply { commit(mapOf("db/changelog/a.sql" to standalone("kept"))) }
        val other = fixture().apply { commit(mapOf("x.sql" to standalone("other"))) }

        serving(source(db, path = "db/changelog", position = 0), source(other, position = 1)) {
            assertEquals(HttpStatusCode.OK, client.post("/refresh").status)
            assertEquals(listOf("oracle kept", "oracle other"), names())

            db.commit(mapOf("db/moved/a.sql" to standalone("moved")))
            val response = client.post("/refresh")

            assertEquals(HttpStatusCode.ServiceUnavailable, response.status)
            assertEquals("refresh_failed", response.json()["error"]!!.jsonObject["code"]!!.text)
            val message = response.json()["error"]!!.jsonObject["message"]!!.text
            assertContains(message, "sources[0] (${db.url})")
            assertContains(message, "db/changelog")
            assertEquals(listOf("oracle kept", "oracle other"), names())
        }
    }

    @Test
    fun `nothing in the response mentions Liquibase, PL-SQL or the source's paths, except inside link`() {
        val db = fixture().apply {
            commit(
                mapOf(
                    "db/changelog/plsql/str_utils.pks" to "--liquibase formatted sql\n--changeset dba:1\n" +
                        packageSpec("analytics.str_utils", "f (a IN NOCOPY VARCHAR2 DEFAULT 'x') RETURN VARCHAR2 DETERMINISTIC") +
                        "--rollback DROP PACKAGE analytics.str_utils;\n",
                )
            )
        }

        serving(source(db, path = "db/changelog")) {
            client.post("/refresh")

            val body = client.get("/api/v1/functions").bodyAsText()
            for (word in listOf("liquibase", "changeset", "rollback", "CREATE", "PACKAGE", "NOCOPY", "DEFAULT", ".pks", "db/changelog", db.url)) {
                assertFalse(word in body, "$word in $body")
            }
        }
    }
}
