package codesource

import org.eclipse.jgit.api.Git
import org.eclipse.jgit.lib.ObjectId
import org.eclipse.jgit.lib.Repository
import org.eclipse.jgit.transport.RefSpec
import org.slf4j.LoggerFactory
import java.io.File

/**
 * A bare clone of [url] in [cloneDir], brought up to date by [update]: cloned
 * the first time, fetched after. Messages about [credentials] call their
 * settings by [names]. Callers serialise updates.
 */
internal class GitMirror(
    private val url: String,
    private val ref: String?,
    private val cloneDir: File,
    private val credentials: Credentials?,
    private val names: CredentialNames = CredentialNames.ENV,
) : AutoCloseable {
    private val log = LoggerFactory.getLogger(GitMirror::class.java)

    private val sshDir = lazy(RemoteSession::privateSshDir)

    private var repository: Repository? = null

    /** A commit of the clone, and the clone it's in. */
    class Tip(val repository: Repository, val commitId: ObjectId)

    /**
     * Brings the clone up to date and returns the commit [ref] (or the
     * remote's default branch) now names. Throws [RefreshFailedException].
     */
    fun update(): Tip {
        val existing = repository
        val tip = try {
            RemoteSession(credentials, sshDir, names).use { session ->
                if (existing == null) clone(session) else fetch(session, existing).let { Tip(existing, resolveCommit(existing)) }
            }
        } catch (e: RefreshFailedException) {
            throw e
        } catch (e: Exception) {
            throw failure(e)
        }
        if (existing == null) log.info("Cloned {}", url) else log.debug("Fetched {}", url)
        return tip
    }

    /** [e], from updating or from using what the update gave, as a refresh failure. */
    fun failure(e: Exception): RefreshFailedException {
        val message = RemoteSession.describe(e, names)?.let { "$url: $it" } ?: e.message ?: e.javaClass.simpleName
        return RefreshFailedException(message, e)
    }

    private fun clone(session: RemoteSession): Tip {
        // A failed earlier attempt may have left a partial clone.
        cloneDir.deleteRecursively()
        val cloned = session.apply(Git.cloneRepository())
            .setURI(url)
            .setDirectory(cloneDir)
            .setBare(true)
            .call()
            .repository
        try {
            fetch(session, cloned) // also picks up tags, which a clone of branches leaves out
            return Tip(cloned, resolveCommit(cloned)).also { repository = cloned }
        } catch (e: Exception) {
            cloned.close()
            throw e
        }
    }

    private fun fetch(session: RemoteSession, repository: Repository) {
        session.apply(Git.wrap(repository).fetch())
            .setRemote(url)
            .setRefSpecs(RefSpec("+refs/heads/*:refs/heads/*"), RefSpec("+refs/tags/*:refs/tags/*"))
            .setRemoveDeletedRefs(true)
            .call()
    }

    private fun resolveCommit(repository: Repository): ObjectId {
        // A bare clone's HEAD follows the remote's default branch.
        val name = ref ?: "HEAD"
        return repository.resolve("$name^{commit}")
            ?: throw RefreshFailedException("Ref '$name' not found in $url")
    }

    override fun close() {
        repository?.close()
        if (sshDir.isInitialized()) sshDir.value.deleteRecursively()
    }
}
