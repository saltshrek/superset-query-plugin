package codesource

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.eclipse.jgit.transport.URIish
import java.io.File
import java.net.URISyntaxException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Credentials for the remote. Secrets are held as files, read when used. */
sealed interface Credentials {
    /** [keyFile] is null when the remote needs no key, but the host must still be known. */
    data class Ssh(val keyFile: File?, val knownHostsFile: File) : Credentials

    data class Http(val username: String, val passwordFile: File) : Credentials
}

/**
 * A repository to read SQL functions from (018). [label] and [names] are what
 * messages call it and its credential settings.
 */
data class FunctionSourceConfig(
    val url: String,
    val ref: String?,
    val credentials: Credentials?,
    /** A template for a link to a line of a file, with `{commit}`, `{path}` and `{line}`. */
    val link: String?,
    val label: String,
    val names: CredentialNames,
    /** How the source's files are read, and the engine its functions run on (020). */
    val engine: Engine = Engine.TRINO,
    /** The folder whose files are read, relative to the source's root; null for all of it (020). */
    val path: String? = null,
)

/** A database engine SQL functions run on, as the API names it. */
enum class Engine(val apiName: String) {
    TRINO("trino"),
    ORACLE("oracle");

    companion object {
        fun named(name: String) = entries.firstOrNull { it.apiName == name }
    }
}

data class Config(
    val url: String,
    val ref: String?,
    val refreshInterval: Duration,
    val dataDir: File?,
    val port: Int,
    val credentials: Credentials?,
    /** The SQL dialect sqlglot parses with; null for its generic one. */
    val sqlDialect: String? = null,
    val functionSources: List<FunctionSourceConfig> = emptyList(),
    /** What the function sources file hides from the catalogue (021). */
    val hiddenFunctions: List<HiddenPath> = emptyList(),
) {
    companion object {
        /**
         * Reads the configuration from [env], and the files it names. Throws
         * [ConfigException] naming the setting at fault for any mistake that
         * can be seen without contacting a remote.
         */
        fun fromEnv(env: Map<String, String>): Config {
            fun value(name: String) = env[name]?.takeIf { it.isNotBlank() }

            val url = value("REPO_URL") ?: throw ConfigException("REPO_URL must be set to the repository to serve")
            val names = CredentialNames.ENV
            val credentials = credentials(
                url, names,
                sshKeyFile = value(names.sshKeyFile),
                sshKnownHostsFile = value(names.sshKnownHostsFile),
                username = value(names.username),
                passwordFile = value(names.passwordFile),
            )
            val functionSourcesFile = value(FUNCTION_SOURCES_FILE)?.let(::functionSourcesFile)

            return Config(
                url = url,
                ref = value("REPO_REF"),
                refreshInterval = (value("REFRESH_INTERVAL_SECONDS")?.toLong() ?: 300).seconds,
                dataDir = value("DATA_DIR")?.let(::File),
                port = value("PORT")?.toInt() ?: 8080,
                credentials = credentials,
                sqlDialect = value("SQL_DIALECT"),
                functionSources = functionSourcesFile?.sources.orEmpty(),
                hiddenFunctions = functionSourcesFile?.hide.orEmpty(),
            )
        }

        private const val FUNCTION_SOURCES_FILE = "FUNCTION_SOURCES_FILE"

        /** What a function sources file says: its sources (018), and what to hide (021). */
        class FunctionSourcesFile(val sources: List<FunctionSourceConfig>, val hide: List<HiddenPath>)

        /**
         * The function sources in the JSON file at [path] (018), and its hide
         * list (021). Messages name the file's setting, the source or entry
         * and the field, and never quote the file, which may sit beside
         * secrets; a hide entry, being a path through the catalogue, is quoted.
         */
        fun functionSourcesFile(path: String): FunctionSourcesFile {
            val file = readableFile(FUNCTION_SOURCES_FILE, path)
            fun fail(message: String): Nothing = throw ConfigException("$FUNCTION_SOURCES_FILE: $message")

            val root = try {
                Json.parseToJsonElement(file.readText())
            } catch (e: SerializationException) {
                fail("'$path' isn't valid JSON")
            }
            val top = root.fields("the file", setOf("credentials", "sources", "hide"), ::fail)
            val default = top["credentials"]?.let { credentialFields(it, "credentials", ::fail) }
            val sources = top["sources"] as? JsonArray ?: fail("sources must be a list of sources")

            val functionSources = sources.mapIndexed { i, element ->
                val at = "sources[$i]"
                val fields = element.fields(at, setOf("url", "ref", "credentials", "link", "engine", "path"), ::fail)
                val url = fields.string("url", at, ::fail) ?: fail("$at: url must be set")
                // A URL with a password in it mustn't be repeated; the position is enough.
                val label = if (hasPassword(url)) at else "$at ($url)"
                fun failHere(message: String): Nothing = fail("$label: $message")

                val (given, names) = when (val own = fields["credentials"]) {
                    null -> default to CredentialNames.prefixed("credentials.", " (the default)", "$at.url")
                    is JsonNull -> null to CredentialNames.prefixed("$at.credentials.", url = "$at.url")
                    else -> credentialFields(own, "$at.credentials", ::fail) to CredentialNames.prefixed("$at.credentials.", url = "$at.url")
                }
                val credentials = try {
                    credentials(
                        url, names,
                        given?.get("sshKeyFile"), given?.get("sshKnownHostsFile"),
                        given?.get("username"), given?.get("passwordFile"),
                    )
                } catch (e: ConfigException) {
                    failHere(e.message!!)
                }
                val link = fields.string("link", at, ::failHere)
                if (link != null && "{path}" !in link) failHere("$at.link must contain {path}")

                val engine = fields.string("engine", at, ::failHere)?.let { name ->
                    Engine.named(name) ?: failHere("$at.engine must be one of ${Engine.entries.joinToString { it.apiName }}")
                } ?: Engine.TRINO
                val path = fields.string("path", at, ::failHere)
                if (path != null && (path.startsWith("/") || path.split('/').contains(".."))) {
                    failHere("$at.path must be a folder within the source: not absolute, and without '..'")
                }

                FunctionSourceConfig(url, fields.string("ref", at, ::failHere), credentials, link, label, names, engine, path)
            }
            return FunctionSourcesFile(functionSources, hide(top["hide"], ::fail))
        }

        /** The paths in a function sources file's `hide` (021), each checked as far as it can be without the catalogue. */
        private fun hide(element: JsonElement?, fail: (String) -> Nothing): List<HiddenPath> {
            if (element == null) return emptyList()
            val entries = element as? JsonArray ?: fail("hide must be a list of paths")
            return entries.mapIndexed { i, entry ->
                val at = "hide[$i]"
                val text = (entry as? JsonPrimitive)?.takeIf { it.isString }?.content ?: fail("$at must be a path, as a string")
                if (text.isBlank()) fail("$at is empty")
                val label = "$at ('$text')"
                val segments = text.split('/')
                if (segments.any { it.isBlank() }) fail("$label has an empty segment")
                if (segments.size > 3) fail("$label has more than three segments: an engine, a package and a name")
                if (Engine.entries.none { it.apiName.equals(segments[0], ignoreCase = true) }) {
                    fail("$label must start with an engine: one of ${Engine.entries.joinToString { it.apiName }}")
                }
                HiddenPath(segments, label)
            }
        }

        private fun JsonElement.fields(at: String, allowed: Set<String>, fail: (String) -> Nothing): JsonObject {
            val obj = this as? JsonObject ?: fail("$at must be an object")
            obj.keys.firstOrNull { it !in allowed }?.let { fail("$at has an unknown field '$it'") }
            return obj
        }

        private fun JsonObject.string(name: String, at: String, fail: (String) -> Nothing): String? =
            when (val value = this[name]) {
                null, is JsonNull -> null
                is JsonPrimitive -> value.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
                    ?: fail("$at.$name must be a non-empty string")
                else -> fail("$at.$name must be a non-empty string")
            }

        private fun credentialFields(element: JsonElement, at: String, fail: (String) -> Nothing): Map<String, String> {
            val fields = element.fields(at, setOf("sshKeyFile", "sshKnownHostsFile", "username", "passwordFile"), fail)
            return fields.keys.mapNotNull { name -> fields.string(name, at, fail)?.let { name to it } }.toMap()
        }

        private fun hasPassword(url: String) = try {
            URIish(url).pass != null
        } catch (e: URISyntaxException) {
            false
        }

        private fun readableFile(name: String, path: String) =
            File(path).takeIf { it.isFile && it.canRead() }
                ?: throw ConfigException("$name: '$path' isn't a readable file")

        /**
         * Credentials for [url] from the settings given, by 005's rules.
         * Messages call the settings by [names].
         */
        private fun credentials(
            url: String,
            names: CredentialNames,
            sshKeyFile: String?,
            sshKnownHostsFile: String?,
            username: String?,
            passwordFile: String?,
        ): Credentials? {
            val uri = try {
                URIish(url)
            } catch (e: URISyntaxException) {
                throw ConfigException("${names.url} isn't a git URL")
            }
            if (uri.pass != null) {
                throw ConfigException("${names.url} contains a password; put it in a file named by ${names.passwordFile} instead")
            }

            val sshKey = sshKeyFile?.let { readableFile(names.sshKeyFile, it) }
            val knownHosts = sshKnownHostsFile?.let { readableFile(names.sshKnownHostsFile, it) }
            val password = passwordFile?.let { readableFile(names.passwordFile, it) }

            return when (uri.transport()) {
                Transport.SSH -> {
                    if (username != null) throw ConfigException("${names.username} is for HTTP(S) remotes, but ${names.url} is SSH")
                    if (password != null) throw ConfigException("${names.passwordFile} is for HTTP(S) remotes, but ${names.url} is SSH")
                    knownHosts ?: throw ConfigException("${names.sshKnownHostsFile} must be set for an SSH remote")
                    Credentials.Ssh(sshKey, knownHosts)
                }
                Transport.HTTP -> {
                    if (sshKey != null) throw ConfigException("${names.sshKeyFile} is for SSH remotes, but ${names.url} is HTTP(S)")
                    if (knownHosts != null) throw ConfigException("${names.sshKnownHostsFile} is for SSH remotes, but ${names.url} is HTTP(S)")
                    when {
                        username != null && password != null -> Credentials.Http(username, password)
                        username != null -> throw ConfigException("${names.username} is set, so ${names.passwordFile} must be too")
                        password != null -> throw ConfigException("${names.passwordFile} is set, so ${names.username} must be too")
                        else -> null
                    }
                }
                Transport.OTHER -> {
                    listOf(
                        names.sshKeyFile to sshKeyFile, names.sshKnownHostsFile to sshKnownHostsFile,
                        names.username to username, names.passwordFile to passwordFile,
                    )
                        .firstOrNull { it.second != null }
                        ?.let { throw ConfigException("${it.first} is set, but ${names.url} is neither SSH nor HTTP(S)") }
                    null
                }
            }
        }

        private enum class Transport { SSH, HTTP, OTHER }

        private fun URIish.transport() = when (scheme?.lowercase()) {
            "ssh", "ssh+git", "git+ssh" -> Transport.SSH
            "http", "https" -> Transport.HTTP
            // scp-like syntax, user@host:path
            null -> if (host != null) Transport.SSH else Transport.OTHER
            else -> Transport.OTHER
        }
    }
}

class ConfigException(message: String) : Exception(message)

/** What messages call a remote's settings, so an operator can find them. */
data class CredentialNames(
    val sshKeyFile: String,
    val sshKnownHostsFile: String,
    val username: String,
    val passwordFile: String,
    val url: String = "REPO_URL",
) {
    companion object {
        /** The served tree's, set by environment variables. */
        val ENV = CredentialNames("REPO_SSH_KEY_FILE", "REPO_SSH_KNOWN_HOSTS_FILE", "REPO_USERNAME", "REPO_PASSWORD_FILE")

        /** Fields of a credentials object in the function sources file. */
        fun prefixed(prefix: String, suffix: String = "", url: String) = CredentialNames(
            "${prefix}sshKeyFile$suffix", "${prefix}sshKnownHostsFile$suffix",
            "${prefix}username$suffix", "${prefix}passwordFile$suffix", url,
        )
    }
}
