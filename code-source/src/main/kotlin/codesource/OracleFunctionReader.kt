package codesource

import org.slf4j.LoggerFactory

/**
 * Reads Oracle functions from SQL and PL/SQL (020): standalone `CREATE
 * FUNCTION`s, and the functions a `CREATE PACKAGE` specification declares.
 * Only headers are read; bodies are skipped, not parsed. Comments and strings
 * are never read as code, so neither are Liquibase's directives. What can't
 * be read is left out and logged.
 *
 * One reader is used for one read of one source: a schema written as a
 * Liquibase property is logged once by each.
 */
class OracleFunctionReader : FunctionReader {
    private val log = LoggerFactory.getLogger(OracleFunctionReader::class.java)

    private var propertySchemaLogged = false

    /** Every file: definitions are found by their SQL, whatever the file is called. */
    override fun reads(path: String) = true

    override fun read(path: String, text: String): List<FunctionDefinition> = Scan(path, tokens(text)).definitions()

    /** Something in a definition that can't be read, which leaves the definition out. */
    private class Unreadable(val what: String) : Exception(what)

    /** A definition that's read but isn't listed: one SQL can't call, or that's out of scope. */
    private class NotListed : Exception()

    private enum class Type { WORD, QUOTED, STRING, PROPERTY, NUMBER, SYMBOL }

    /**
     * A token: [text] is a quoted identifier's or a property's content, and
     * otherwise [raw], the source text. [spaced] when something (space or a
     * comment) separates it from the token before.
     */
    private class Token(val type: Type, val raw: String, val text: String, val line: Int, val spaced: Boolean) {
        fun isWord(word: String) = type == Type.WORD && raw.equals(word, ignoreCase = true)
        fun isSymbol(symbol: String) = type == Type.SYMBOL && raw == symbol
    }

    private inner class Scan(private val path: String, private val tokens: List<Token>) {
        private fun at(i: Int): Token? = tokens.getOrNull(i)
        private fun word(i: Int, word: String) = at(i)?.isWord(word) == true
        private fun symbol(i: Int, symbol: String) = at(i)?.isSymbol(symbol) == true

        fun definitions(): List<FunctionDefinition> {
            val found = mutableListOf<FunctionDefinition>()
            var i = 0
            while (i < tokens.size) {
                if (!word(i, "CREATE")) {
                    i++
                    continue
                }
                var j = i + 1
                if (word(j, "OR") && word(j + 1, "REPLACE")) j += 2
                if (word(j, "EDITIONABLE") || word(j, "NONEDITIONABLE")) j++
                i = when {
                    word(j, "FUNCTION") -> attempt(i) { standalone(i, j + 1, found) }
                    word(j, "PACKAGE") && !word(j + 1, "BODY") -> attempt(i) { packageSpecification(i, j + 1, found) }
                    else -> i + 1
                }
            }
            return found
        }

        /** Where to go on from: [read]'s answer, or the token after [start] if it can't read the definition there. */
        private fun attempt(start: Int, read: () -> Int): Int = try {
            read()
        } catch (e: Unreadable) {
            log.warn("{}:{}: left out a function, as its {} can't be read", path, tokens[start].line, e.what)
            start + 1
        } catch (e: NotListed) {
            start + 1
        }

        /** `CREATE ... FUNCTION` at [create], its name from [i]. Adds it to [found] and returns where it ends. */
        private fun standalone(create: Int, i: Int, found: MutableList<FunctionDefinition>): Int {
            val (schema, name, next) = qualifiedName(i)
            val header = functionHeader(next)
            found += header.definition(name, schema, packageName = null, line = tokens[create].line)
                .copy(replaceable = Replaceable("function ${schema.orEmpty()}.$name", tokens[create].line))
            return header.end
        }

        /**
         * `CREATE ... PACKAGE` at [create], its name from [i]: adds each function
         * its specification declares to [found], and returns where it ends.
         */
        private fun packageSpecification(create: Int, i: Int, found: MutableList<FunctionDefinition>): Int {
            val (schema, name, next) = qualifiedName(i)
            val replaceable = Replaceable("package ${schema.orEmpty()}.$name", tokens[create].line)
            var k = skipClauses(next, "package", ends = { it.isWord("IS") || it.isWord("AS") }) + 1
            val functions = mutableListOf<FunctionDefinition>()
            var parentheses = 0
            var cases = 0
            while (true) {
                val token = at(k) ?: throw Unreadable("package")
                when {
                    token.isSymbol("(") -> parentheses++
                    token.isSymbol(")") -> parentheses = maxOf(0, parentheses - 1)
                    // Nothing in a specification spans a ';' in parentheses: one that seems to is a mistake.
                    token.isSymbol(";") -> parentheses = 0
                    parentheses > 0 -> {}
                    token.isWord("CREATE") -> throw Unreadable("package")
                    token.isWord("CASE") -> cases++
                    token.isWord("END") && cases > 0 -> cases--
                    token.isWord("END") -> {
                        found += functions
                        return k + 1
                    }
                    token.isWord("FUNCTION") -> {
                        val declaration = k
                        k = try {
                            val (functionName, afterName) = name(k + 1)
                            val header = functionHeader(afterName)
                            functions += header.definition(functionName, schema, name, token.line).copy(replaceable = replaceable)
                            header.end
                        } catch (e: Unreadable) {
                            log.warn("{}:{}: left out a function, as its {} can't be read", path, token.line, e.what)
                            declaration + 1
                        } catch (e: NotListed) {
                            declaration + 1
                        }
                        continue
                    }
                }
                k++
            }
        }

        private inner class Header(
            val arguments: List<FunctionArgument>,
            val returns: String,
            val deterministic: Boolean,
            val kind: FunctionKind,
            /** The token after the header. */
            val end: Int,
        ) {
            fun definition(name: String, schema: String?, packageName: String?, line: Int) = FunctionDefinition(
                name = name,
                kind = kind,
                aliases = emptyList(),
                description = null,
                arguments = arguments,
                // Oracle has no way to declare that a function never returns null.
                returns = FunctionResult(returns, nullable = true),
                deterministic = deterministic,
                path = path,
                line = line,
                schema = schema,
                packageName = packageName,
            )
        }

        /** A function's header from its arguments (or `RETURN`, without any) at [i], to `IS`, `AS` or `;`. */
        private fun functionHeader(i: Int): Header {
            var k = i
            val arguments = if (symbol(k, "(")) arguments(k).also { k = it.second }.first else emptyList()
            if (!word(k, "RETURN")) throw Unreadable("result type")
            val typeStart = k + 1
            while (at(k + 1)?.let { !it.isSymbol(";") && !(it.type == Type.WORD && it.raw.uppercase() in CLAUSES) } == true) k++
            if (k < typeStart) throw Unreadable("result type")
            val returns = text(typeStart, k + 1)

            var deterministic = false
            var kind = FunctionKind.SCALAR
            var pipelined = false
            val end = skipClauses(k + 1, "declaration", { it.isWord("IS") || it.isWord("AS") || it.isSymbol(";") }) { j ->
                when {
                    word(j, "DETERMINISTIC") -> deterministic = true
                    word(j, "PIPELINED") -> pipelined = true
                    word(j, "AGGREGATE") && word(j + 1, "USING") -> kind = FunctionKind.AGGREGATE
                }
            }
            // Table functions are out of scope (020's decisions).
            if (pipelined) throw NotListed()
            return Header(arguments, returns, deterministic, kind, end + 1)
        }

        /**
         * The index of the first token from [i] that [ends] accepts, outside
         * parentheses, telling [each] about every other token there. Throws
         * if a ';' or the end of the file comes first, calling it [what].
         */
        private fun skipClauses(i: Int, what: String, ends: (Token) -> Boolean, each: (Int) -> Unit = {}): Int {
            var k = i
            while (true) {
                val token = at(k) ?: throw Unreadable(what)
                when {
                    ends(token) -> return k
                    token.isSymbol(";") -> throw Unreadable(what)
                    token.isSymbol("(") -> k = closing(k, what)
                    else -> each(k)
                }
                k++
            }
        }

        /** The index of the `)` that closes the `(` at [open]. A ';' or the end of the file first can't be read. */
        private fun closing(open: Int, what: String): Int {
            var depth = 0
            var k = open
            while (true) {
                val token = at(k) ?: throw Unreadable(what)
                when {
                    token.isSymbol("(") -> depth++
                    token.isSymbol(")") -> if (--depth == 0) return k
                    token.isSymbol(";") -> throw Unreadable(what)
                }
                k++
            }
        }

        /** The arguments in the list opening at [open], and the token after it. */
        private fun arguments(open: Int): Pair<List<FunctionArgument>, Int> {
            val close = closing(open, "argument list")
            val pieces = mutableListOf<IntRange>()
            var start = open + 1
            var depth = 0
            for (k in open + 1 until close) {
                when {
                    symbol(k, "(") -> depth++
                    symbol(k, ")") -> depth--
                    symbol(k, ",") && depth == 0 -> {
                        pieces += start until k
                        start = k + 1
                    }
                }
            }
            pieces += start until close
            if (pieces.size == 1 && pieces[0].isEmpty()) return emptyList<FunctionArgument>() to close + 1
            return pieces.map(::argument) to close + 1
        }

        /** `name [IN] [OUT] [NOCOPY] type [{DEFAULT | :=} value]`, in [range]. */
        private fun argument(range: IntRange): FunctionArgument {
            if (range.isEmpty()) throw Unreadable("argument list")
            val (name, afterName) = name(range.first)
            var k = afterName
            var out = false
            while (k <= range.last && (word(k, "IN") || word(k, "OUT") || word(k, "NOCOPY"))) {
                if (word(k, "OUT")) out = true
                k++
            }
            // SQL can't call a function with an OUT argument.
            if (out) throw NotListed()
            val typeStart = k
            while (k <= range.last && !word(k, "DEFAULT") && !symbol(k, ":=")) k++
            if (k == typeStart) throw Unreadable("argument type")
            // Oracle has no way to declare that an argument is never null.
            return FunctionArgument(name, text(typeStart, k), nullable = true, optional = k <= range.last)
        }

        /** `[schema.]name` from [i]: the schema (null if none, or if it's a Liquibase property), the name, and the token after. */
        private fun qualifiedName(i: Int): Triple<String?, String, Int> {
            if (!symbol(i + 1, ".")) return name(i).let { (name, next) -> Triple(null, name, next) }
            val first = at(i)
            val schema = when {
                first?.type == Type.PROPERTY || (first?.type == Type.QUOTED && first.text.startsWith("${'$'}{")) -> {
                    if (!propertySchemaLogged) {
                        log.warn("{}:{}: a schema is a Liquibase property, so it's left out", path, first.line)
                        propertySchemaLogged = true
                    }
                    null
                }
                else -> name(i).first
            }
            val (name, next) = name(i + 2)
            return Triple(schema, name, next)
        }

        /** The identifier at [i], lower case and unquoted, and the token after it. */
        private fun name(i: Int): Pair<String, Int> {
            val token = at(i)
            if (token == null || (token.type != Type.WORD && token.type != Type.QUOTED)) throw Unreadable("name")
            return token.text.lowercase() to i + 1
        }

        /** Tokens [from] until [until] as written, with a single space wherever something separated them. */
        private fun text(from: Int, until: Int) = buildString {
            for (k in from until until) {
                if (k > from && tokens[k].spaced) append(' ')
                append(tokens[k].raw)
            }
        }
    }

    private companion object {
        /** Words that end a function's result type: its clauses, and `IS` or `AS` before its body. */
        val CLAUSES = setOf(
            "IS", "AS", "DETERMINISTIC", "PIPELINED", "PARALLEL_ENABLE", "RESULT_CACHE", "AGGREGATE",
            "AUTHID", "ACCESSIBLE", "DEFAULT", "SHARING", "SQL_MACRO",
        )

        /** [text] as tokens, without comments or space. */
        fun tokens(text: String): List<Token> {
            val tokens = mutableListOf<Token>()
            var i = 0
            var line = 1
            var spaced = false

            fun add(type: Type, end: Int, value: String = text.substring(i, end)) {
                val raw = text.substring(i, end)
                tokens += Token(type, raw, value, line, spaced)
                line += raw.count { it == '\n' }
                spaced = false
                i = end
            }

            /** The index after [close] from [from], or the end of the text. */
            fun after(close: String, from: Int) = text.indexOf(close, from).let { if (it < 0) text.length else it + close.length }

            while (i < text.length) {
                val c = text[i]
                val next = text.getOrNull(i + 1)
                when {
                    c.isWhitespace() -> {
                        if (c == '\n') line++
                        spaced = true
                        i++
                    }
                    c == '-' && next == '-' -> {
                        i = text.indexOf('\n', i).let { if (it < 0) text.length else it }
                        spaced = true
                    }
                    c == '/' && next == '*' -> {
                        val end = after("*/", i + 2)
                        line += text.substring(i, end).count { it == '\n' }
                        i = end
                        spaced = true
                    }
                    c == '\'' -> add(Type.STRING, stringEnd(text, i))
                    c == '"' -> add(Type.QUOTED, after("\"", i + 1), text.substring(i + 1, after("\"", i + 1)).removeSuffix("\""))
                    c == '$' && next == '{' -> {
                        val end = after("}", i + 2)
                        add(Type.PROPERTY, end, text.substring(i + 2, end).removeSuffix("}"))
                    }
                    c.isLetter() -> {
                        var end = i + 1
                        while (end < text.length && (text[end].isLetterOrDigit() || text[end] in "_$#")) end++
                        val word = text.substring(i, end).lowercase()
                        when {
                            // q'[...]', nq'{...}': strings quoted by a character of their own.
                            (word == "q" || word == "nq") && text.getOrNull(end) == '\'' -> add(Type.STRING, quotedStringEnd(text, end))
                            // n'...', u'...': national and Unicode strings.
                            (word == "n" || word == "u") && text.getOrNull(end) == '\'' -> add(Type.STRING, stringEnd(text, end))
                            else -> add(Type.WORD, end)
                        }
                    }
                    c.isDigit() -> {
                        var end = i + 1
                        while (end < text.length && (text[end].isLetterOrDigit() || text[end] == '.')) end++
                        add(Type.NUMBER, end)
                    }
                    c == ':' && next == '=' -> add(Type.SYMBOL, i + 2)
                    c == '=' && next == '>' -> add(Type.SYMBOL, i + 2)
                    else -> add(Type.SYMBOL, i + 1)
                }
            }
            return tokens
        }

        /** The index after the string opening with the `'` at [open], `''` being a quote within it. */
        fun stringEnd(text: String, open: Int): Int {
            var k = open + 1
            while (k < text.length) {
                if (text[k] == '\'') {
                    if (text.getOrNull(k + 1) == '\'') k += 2 else return k + 1
                } else {
                    k++
                }
            }
            return text.length
        }

        /** The index after a `q'` string whose `'` is at [quote]: `q'[...]'`, or any other character for both ends. */
        fun quotedStringEnd(text: String, quote: Int): Int {
            val open = text.getOrNull(quote + 1) ?: return text.length
            val close = when (open) {
                '[' -> ']'
                '(' -> ')'
                '{' -> '}'
                '<' -> '>'
                else -> open
            }
            val end = text.indexOf("$close'", quote + 2)
            return if (end < 0) text.length else end + 2
        }
    }
}
