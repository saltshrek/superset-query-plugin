package codesource

import org.eclipse.jgit.lib.FileMode
import org.eclipse.jgit.lib.ObjectId
import org.eclipse.jgit.lib.Repository
import org.eclipse.jgit.revwalk.RevWalk
import org.eclipse.jgit.treewalk.TreeWalk
import org.slf4j.LoggerFactory
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.time.Instant

/**
 * A SQL function, with each of its signatures (018): the [engine] it runs on,
 * and the [schema] and [packageName] it's called by, when it has them (020).
 */
data class SqlFunction(
    val engine: Engine,
    val schema: String?,
    val packageName: String?,
    val name: String,
    val kind: FunctionKind,
    val aliases: List<String>,
    val description: String?,
    val signatures: List<SqlFunctionSignature>,
)

data class SqlFunctionSignature(
    val arguments: List<FunctionArgument>,
    val returns: FunctionResult,
    val deterministic: Boolean,
    val description: String?,
    /** Where it's defined, from its source's link template; null without one. */
    val link: String?,
)

/**
 * The SQL functions defined in [sources], each read by its engine's reader.
 * Each source is a clone kept in its own directory under [cloneDir], refreshed
 * with the tree. A source that fails keeps what it last read. Functions under
 * any of [hide]'s paths are left out (021).
 */
class FunctionCatalogue(
    sources: List<FunctionSourceConfig>,
    cloneDir: File,
    private val hide: List<HiddenPath> = emptyList(),
) : Refreshable, AutoCloseable {
    private val log = LoggerFactory.getLogger(FunctionCatalogue::class.java)

    /** What one source last gave: the commit read and the functions in it. */
    private class Read(val commitId: ObjectId, val definitions: List<FunctionDefinition>)

    private class Source(val config: FunctionSourceConfig, val mirror: GitMirror) {
        @Volatile var read: Read? = null
        @Volatile var tried = false
    }

    private val sources = sources.mapIndexed { i, config ->
        Source(config, GitMirror(config.url, config.ref, File(cloneDir, "$i.git"), config.credentials, config.names))
    }

    // Rebuilt whole after each refresh, so readers never see half of one.
    @Volatile
    private var functions: List<SqlFunction> = emptyList()

    private val refreshLock = Any()

    /** Ready once every source has been tried, whether or not it loaded. */
    override val isReady: Boolean get() = sources.all { it.tried }

    fun functions(): List<SqlFunction> = functions

    override fun refresh() = synchronized(refreshLock) {
        val failures = sources.mapNotNull { source ->
            try {
                val tip = source.mirror.update()
                if (source.read?.commitId != tip.commitId) {
                    source.read = Read(tip.commitId, definitions(source.config, tip.repository, tip.commitId))
                }
                null
            } catch (e: RefreshFailedException) {
                "function source ${source.config.label}: ${e.message}"
            } catch (e: Exception) {
                "function source ${source.config.label}: ${source.mirror.failure(e).message}"
            } finally {
                source.tried = true
            }
        }
        functions = shown(merge())
        if (failures.isNotEmpty()) throw RefreshFailedException(failures.joinToString("; "))
    }

    /**
     * The functions defined in the files under [config]'s path that its
     * engine's reader reads, in path order, then line order, leaving out those
     * a newer definition replaces.
     */
    private fun definitions(config: FunctionSourceConfig, repository: Repository, commitId: ObjectId): List<FunctionDefinition> {
        val reader = reader(config.engine)
        val tree = RevWalk(repository).use { it.parseCommit(commitId).tree }
        val folder = config.path
        if (folder != null) {
            val isFolder = TreeWalk.forPath(repository, folder, tree)?.use { it.getFileMode(0) == FileMode.TREE } ?: false
            if (!isFolder) throw RefreshFailedException("its path '$folder' isn't a folder in it")
        }
        val files = buildList {
            TreeWalk(repository).use { walk ->
                walk.addTree(tree)
                walk.isRecursive = true
                while (walk.next()) {
                    val mode = walk.getFileMode(0)
                    val path = walk.pathString
                    if ((mode == FileMode.REGULAR_FILE || mode == FileMode.EXECUTABLE_FILE) &&
                        (folder == null || path.startsWith("$folder/")) && reader.reads(path)
                    ) {
                        add(path to walk.getObjectId(0))
                    }
                }
            }
        }
        val read = files
            .sortedWith { a, b -> CODE_POINT_ORDER.compare(a.first, b.first) }
            .flatMap { (path, id) ->
                val text = text(repository, id)
                if (text == null) {
                    log.warn("{}: left out, as it isn't UTF-8 text of at most 1 MiB", path)
                    emptyList()
                } else {
                    reader.read(path, text).sortedBy { it.line }
                }
            }
        return newest(repository, commitId, read)
    }

    /**
     * [definitions] without those a newer one replaces (020): newer is in a
     * file last changed by a later commit, or later in the same file. Files
     * last changed by the same commit are taken in path order.
     */
    private fun newest(repository: Repository, commitId: ObjectId, definitions: List<FunctionDefinition>): List<FunctionDefinition> {
        fun FunctionDefinition.at() = path to replaceable!!.line
        val contested = definitions
            .filter { it.replaceable != null }
            .groupBy { it.replaceable!!.key }
            .filterValues { found -> found.map { it.at() }.distinct().size > 1 }
        if (contested.isEmpty()) return definitions

        // Only files with a definition that's replaced, or replaces one, need their history.
        val paths = contested.values.flatten().mapNotNull { RepoPath.parse(it.path) }.toSet()
        val changed = lastModified(repository, commitId, paths).mapKeys { it.key.value }
        val newer = compareBy<FunctionDefinition> { changed[it.path] ?: Instant.MIN }
            .then { a, b -> CODE_POINT_ORDER.compare(a.path, b.path) }
            .thenBy { it.replaceable!!.line }
        val newest = contested.mapValues { (_, found) -> found.maxWith(newer).at() }
        return definitions.filter { definition ->
            val key = definition.replaceable?.key ?: return@filter true
            newest[key]?.let { it == definition.at() } ?: true
        }
    }

    private fun text(repository: Repository, id: ObjectId): String? {
        val loader = repository.open(id)
        if (loader.size > ReadResult.MAX_BYTES) return null
        return try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(loader.bytes))
                .toString()
                .removePrefix("﻿")
        } catch (e: CharacterCodingException) {
            null
        }
    }

    /** What overloads of one function share (020). */
    private data class Identity(val engine: Engine, val schema: String?, val packageName: String?, val name: String, val kind: FunctionKind)

    /** Every source's functions, overloads merged by engine, schema, package, name and kind, in the API's order. */
    private fun merge(): List<SqlFunction> {
        val signatures = sources.flatMap { source ->
            val read = source.read ?: return@flatMap emptyList()
            read.definitions.map { definition ->
                Identity(source.config.engine, definition.schema, definition.packageName, definition.name, definition.kind) to
                    (definition to link(source.config.link, read.commitId, definition))
            }
        }
        return signatures
            .groupBy({ it.first }, { it.second })
            .map { (identity, found) ->
                val definitions = found.map { it.first }
                SqlFunction(
                    engine = identity.engine,
                    schema = identity.schema,
                    packageName = identity.packageName,
                    name = identity.name,
                    kind = identity.kind,
                    aliases = definitions.flatMap { it.aliases }.distinct().sorted(),
                    description = definitions.firstNotNullOfOrNull { it.description },
                    signatures = found.map { (definition, link) ->
                        SqlFunctionSignature(definition.arguments, definition.returns, definition.deterministic, definition.description, link)
                    },
                )
            }
            .sortedWith(
                compareBy<SqlFunction> { it.engine.apiName }
                    .then(compareBy(nullsFirst(CODE_POINT_ORDER)) { it.schema })
                    .then(compareBy(nullsFirst(CODE_POINT_ORDER)) { it.packageName })
                    .then { a, b -> CODE_POINT_ORDER.compare(a.name, b.name) }
                    .thenBy { it.kind },
            )
    }

    /** [functions] without those [hide] hides, logging each path that hid none of them (021). */
    private fun shown(functions: List<SqlFunction>): List<SqlFunction> {
        if (hide.isEmpty()) return functions
        val used = mutableSetOf<HiddenPath>()
        val shown = functions.filter { function ->
            val hiding = hide.filter { it.hides(function) }
            used += hiding
            hiding.isEmpty()
        }
        hide.filterNot { it in used }.forEach { log.warn("Function sources' {} hides no function in the catalogue", it.label) }
        return shown
    }

    private fun link(template: String?, commitId: ObjectId, definition: FunctionDefinition): String? =
        template
            ?.replace("{commit}", commitId.name)
            ?.replace("{path}", encodePath(definition.path))
            ?.replace("{line}", definition.line.toString())

    override fun close() {
        sources.forEach { it.mirror.close() }
    }

    companion object {
        /** Strings in code-point order, as UTF-8's bytes are. */
        private val CODE_POINT_ORDER = Comparator<String> { a, b -> java.util.Arrays.compareUnsigned(a.toByteArray(), b.toByteArray()) }

        /** A new reader for [engine]'s sources, for one read of one source. */
        private fun reader(engine: Engine): FunctionReader = when (engine) {
            Engine.TRINO -> TrinoFunctionReader()
            Engine.ORACLE -> OracleFunctionReader()
        }

        /** A catalogue with no sources: always ready, always empty. */
        fun empty() = FunctionCatalogue(emptyList(), File("unused"))

        /** [path] with each segment percent-encoded as a URL path needs, `/` kept between them. */
        fun encodePath(path: String): String = path.split('/').joinToString("/") { segment ->
            buildString {
                for (byte in segment.toByteArray(Charsets.UTF_8)) {
                    val c = byte.toInt() and 0xff
                    if (c.toChar() in UNRESERVED) append(c.toChar()) else append("%%%02X".format(c))
                }
            }
        }

        private val UNRESERVED = ('A'..'Z') + ('a'..'z') + ('0'..'9') + listOf('-', '.', '_', '~')
    }
}
