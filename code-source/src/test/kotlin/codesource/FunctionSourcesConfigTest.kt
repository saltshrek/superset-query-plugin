package codesource

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull

// docs/features/018-function-catalogue.md: Function sources
class FunctionSourcesConfigTest {
    private val dir: File = Files.createTempDirectory("function-sources").toFile()

    @AfterTest
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun secret(name: String) = File(dir, name).apply { writeText("secret") }.path

    private fun env(json: String) = mapOf(
        "REPO_URL" to "file:///srv/git/examples.git",
        "FUNCTION_SOURCES_FILE" to File(dir, "function-sources.json").apply { writeText(json) }.path,
    )

    private fun sources(json: String) = Config.fromEnv(env(json)).functionSources

    private fun failure(json: String) = assertFailsWith<ConfigException> { Config.fromEnv(env(json)) }.message!!

    @Test
    fun `without FUNCTION_SOURCES_FILE there are no function sources`() {
        assertEquals(emptyList(), Config.fromEnv(mapOf("REPO_URL" to "file:///srv/git/examples.git")).functionSources)
    }

    @Test
    fun `each source has a url, and may have a ref and a link`() {
        val (first, second) = sources(
            """
            { "sources": [
                { "url": "https://example.com/udfs.git", "ref": "release",
                  "link": "https://example.com/udfs/blob/{commit}/{path}#L{line}" },
                { "url": "file:///srv/git/more-udfs.git" }
            ] }
            """
        )

        assertEquals("https://example.com/udfs.git", first.url)
        assertEquals("release", first.ref)
        assertEquals("https://example.com/udfs/blob/{commit}/{path}#L{line}", first.link)
        assertEquals("file:///srv/git/more-udfs.git", second.url)
        assertNull(second.ref)
        assertNull(second.link)
    }

    @Test
    fun `sources without credentials of their own use the default`() {
        val key = secret("key")
        val knownHosts = secret("known_hosts")

        val (source) = sources(
            """
            { "credentials": { "sshKeyFile": "$key", "sshKnownHostsFile": "$knownHosts" },
              "sources": [ { "url": "git@example.com:data/udfs.git" } ] }
            """
        )

        assertEquals(Credentials.Ssh(File(key), File(knownHosts)), source.credentials)
    }

    @Test
    fun `a source's own credentials replace the default whole`() {
        val token = secret("token")

        val (source) = sources(
            """
            { "credentials": { "sshKeyFile": "${secret("key")}", "sshKnownHostsFile": "${secret("known_hosts")}" },
              "sources": [ { "url": "https://example.com/udfs.git",
                             "credentials": { "username": "reader", "passwordFile": "$token" } } ] }
            """
        )

        assertEquals(Credentials.Http("reader", File(token)), source.credentials)
    }

    @Test
    fun `credentials of null mean a source needs none, whatever the default`() {
        val (source) = sources(
            """
            { "credentials": { "username": "reader", "passwordFile": "${secret("token")}" },
              "sources": [ { "url": "https://example.com/public.git", "credentials": null } ] }
            """
        )

        assertNull(source.credentials)
    }

    @Test
    fun `005's rules apply to the credentials a source ends up with, naming that source`() {
        val message = failure(
            """
            { "credentials": { "sshKeyFile": "${secret("key")}", "sshKnownHostsFile": "${secret("known_hosts")}" },
              "sources": [
                { "url": "git@example.com:data/udfs.git" },
                { "url": "https://example.com/other.git" }
              ] }
            """
        )

        assertContains(message, "FUNCTION_SOURCES_FILE")
        assertContains(message, "sources[1] (https://example.com/other.git)")
        assertContains(message, "credentials.sshKeyFile (the default)")
    }

    @Test
    fun `a source's own credential mistakes name its own fields`() {
        val message = failure(
            """
            { "sources": [ { "url": "https://example.com/udfs.git", "credentials": { "username": "reader" } } ] }
            """
        )

        assertContains(message, "sources[0].credentials.passwordFile")
    }

    @Test
    fun `a credential file that doesn't exist is refused`() {
        val message = failure(
            """
            { "credentials": { "username": "reader", "passwordFile": "${File(dir, "missing").path}" },
              "sources": [ { "url": "https://example.com/udfs.git" } ] }
            """
        )

        assertContains(message, "credentials.passwordFile")
    }

    @Test
    fun `a missing url is refused`() {
        assertContains(failure("""{ "sources": [ { "ref": "main" } ] }"""), "sources[0]: url must be set")
    }

    @Test
    fun `unknown fields are refused, wherever they are`() {
        assertContains(failure("""{ "sources": [], "extra": 1 }"""), "unknown field 'extra'")
        assertContains(failure("""{ "sources": [ { "url": "file:///u.git", "branch": "x" } ] }"""), "unknown field 'branch'")
        assertContains(
            failure("""{ "sources": [ { "url": "file:///u.git", "credentials": { "token": "x" } } ] }"""),
            "unknown field 'token'",
        )
    }

    @Test
    fun `a link without {path} is refused`() {
        val message = failure("""{ "sources": [ { "url": "file:///u.git", "link": "https://example.com/{commit}" } ] }""")

        assertContains(message, "sources[0].link")
        assertContains(message, "{path}")
    }

    @Test
    fun `malformed JSON is refused without quoting the file`() {
        val message = failure("""{ "sources": [ { "url": "file:///u.git", "hunter2" } ] }""")

        assertContains(message, "isn't valid JSON")
        assertFalse("hunter2" in message)
    }

    @Test
    fun `a password in a source's url is refused without repeating it`() {
        val message = failure("""{ "sources": [ { "url": "https://reader:hunter2@example.com/udfs.git" } ] }""")

        assertContains(message, "sources[0]")
        assertContains(message, "passwordFile")
        assertFalse("hunter2" in message)
        assertFalse("example.com" in message)
    }

    @Test
    fun `a sources file that can't be read is refused`() {
        val env = mapOf("REPO_URL" to "file:///srv/git/examples.git", "FUNCTION_SOURCES_FILE" to File(dir, "missing.json").path)

        assertContains(assertFailsWith<ConfigException> { Config.fromEnv(env) }.message!!, "FUNCTION_SOURCES_FILE")
    }

    // docs/features/020-oracle-functions.md: Function sources

    @Test
    fun `a source may say its engine and the folder to read, and is Trino's, whole, without them`() {
        val (oracle, trino) = sources(
            """
            { "sources": [
                { "url": "file:///srv/git/oracle-db.git", "engine": "oracle", "path": "db/changelog" },
                { "url": "file:///srv/git/udfs.git" }
            ] }
            """
        )

        assertEquals(Engine.ORACLE, oracle.engine)
        assertEquals("db/changelog", oracle.path)
        assertEquals(Engine.TRINO, trino.engine)
        assertNull(trino.path)
    }

    @Test
    fun `an unknown engine is refused, naming the source and field`() {
        val message = failure("""{ "sources": [ { "url": "file:///u.git", "engine": "postgres" } ] }""")

        assertContains(message, "sources[0] (file:///u.git)")
        assertContains(message, "sources[0].engine")
    }

    @Test
    fun `an absolute path, or one with a dot-dot segment, is refused, naming the source and field`() {
        for (path in listOf("/db/changelog", "db/../secrets", "..")) {
            val message = failure("""{ "sources": [ { "url": "file:///u.git", "path": "$path" } ] }""")

            assertContains(message, "sources[0] (file:///u.git)")
            assertContains(message, "sources[0].path")
        }
    }

    // docs/features/021-hide-functions.md: The hide list

    private fun hideFailure(hide: String) = failure("""{ "sources": [], "hide": $hide }""")

    @Test
    fun `without hide, nothing is hidden`() {
        assertEquals(emptyList(), Config.fromEnv(env("""{ "sources": [] }""")).hiddenFunctions)
    }

    @Test
    fun `a hide that isn't a list of strings is refused, naming the entry`() {
        assertContains(hideFailure(""""oracle""""), "hide must be a list")
        assertContains(hideFailure("""["oracle", 3]"""), "hide[1]")
        assertContains(hideFailure("""["oracle", { "path": "trino" }]"""), "hide[1]")
    }

    @Test
    fun `an empty path or segment is refused, naming the entry`() {
        for (path in listOf("", "oracle/", "/oracle", "oracle//old_fn")) {
            val message = hideFailure("""["trino", "$path"]""")

            assertContains(message, "FUNCTION_SOURCES_FILE")
            assertContains(message, "hide[1]")
        }
    }

    @Test
    fun `more than three segments are refused, naming the entry`() {
        val message = hideFailure("""["oracle/analytics/str_utils/reverse_str"]""")

        assertContains(message, "hide[0]")
        assertContains(message, "three segments")
    }

    @Test
    fun `an engine code-source doesn't know is refused, naming the entry`() {
        val message = hideFailure("""["oracle", "postgres/old_fn"]""")

        assertContains(message, "hide[1]")
        assertContains(message, "engine")
    }
}
