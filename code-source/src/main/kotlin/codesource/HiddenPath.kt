package codesource

/**
 * An entry in the function sources file's `hide` list (021): a path through
 * the catalogue that hides every function at it or under it. [label] names
 * the entry in messages.
 */
data class HiddenPath(val segments: List<String>, val label: String) {
    /** Whether [function]'s path starts with this one's segments, ignoring case. */
    fun hides(function: SqlFunction): Boolean {
        val path = function.path()
        return segments.size <= path.size && segments.indices.all { segments[it].equals(path[it], ignoreCase = true) }
    }
}

/**
 * Where [this] function is in the catalogue (021), as the panel's tree shows
 * it: its engine, then its package if it has one, then its name. A package or
 * a name has its schema in front, when it has one, as it's called.
 */
fun SqlFunction.path(): List<String> {
    fun called(name: String) = listOfNotNull(schema, name).joinToString(".")
    return listOfNotNull(engine.apiName, packageName?.let(::called), if (packageName == null) called(name) else name)
}
