package codesource

import com.github.javaparser.JavaParser
import com.github.javaparser.ParserConfiguration
import com.github.javaparser.ast.CompilationUnit
import com.github.javaparser.ast.Node
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration
import com.github.javaparser.ast.body.FieldDeclaration
import com.github.javaparser.ast.body.MethodDeclaration
import com.github.javaparser.ast.expr.AnnotationExpr
import com.github.javaparser.ast.expr.ArrayInitializerExpr
import com.github.javaparser.ast.expr.BinaryExpr
import com.github.javaparser.ast.expr.BooleanLiteralExpr
import com.github.javaparser.ast.expr.EnclosedExpr
import com.github.javaparser.ast.expr.Expression
import com.github.javaparser.ast.expr.FieldAccessExpr
import com.github.javaparser.ast.expr.NameExpr
import com.github.javaparser.ast.expr.NormalAnnotationExpr
import com.github.javaparser.ast.expr.SingleMemberAnnotationExpr
import com.github.javaparser.ast.expr.StringLiteralExpr
import com.github.javaparser.ast.expr.TextBlockLiteralExpr
import com.github.javaparser.ast.nodeTypes.NodeWithAnnotations
import org.slf4j.LoggerFactory

enum class FunctionKind { SCALAR, AGGREGATE, WINDOW }

/**
 * An argument of a SQL function. [name] is for showing a user, and null when
 * the source gives none. [optional] when a call may leave it out (020).
 */
data class FunctionArgument(val name: String?, val type: String, val nullable: Boolean, val optional: Boolean = false)

data class FunctionResult(val type: String, val nullable: Boolean)

/** One signature of a SQL function, and the line of the file in its source that defines it. */
data class FunctionDefinition(
    val name: String,
    val kind: FunctionKind,
    val aliases: List<String>,
    val description: String?,
    val arguments: List<FunctionArgument>,
    val returns: FunctionResult,
    val deterministic: Boolean,
    val path: String,
    val line: Int,
    /** The schema the definition names, lower case; null when it names none (020). */
    val schema: String? = null,
    /** The package it's declared in, lower case; null when it's in none (020). */
    val packageName: String? = null,
    /** The definition a newer one of the same [Replaceable.key] replaces whole; null when nothing replaces it (020). */
    val replaceable: Replaceable? = null,
)

/**
 * A definition that a newer one with the same [key] replaces whole, as Oracle
 * replaces a function or a package's specification. [line] is where it starts
 * in its file: all of a package's functions share it.
 */
data class Replaceable(val key: String, val line: Int)

/** Finds the SQL functions a source's files define (018). */
interface FunctionReader {
    /** Whether [path] is a file this reader reads. */
    fun reads(path: String): Boolean

    /** The functions defined in [text], the file at [path]. Never throws for what's in the file. */
    fun read(path: String, text: String): List<FunctionDefinition>
}

/**
 * Reads Trino plugin functions from Java by their annotations, as Trino reads
 * them, without compiling anything. What can't be worked out is left out and
 * logged.
 */
class TrinoFunctionReader : FunctionReader {
    private val log = LoggerFactory.getLogger(TrinoFunctionReader::class.java)

    override fun reads(path: String) = path.endsWith(".java")

    override fun read(path: String, text: String): List<FunctionDefinition> {
        val parsed = JavaParser(ParserConfiguration().setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_21)).parse(text)
        val unit = parsed.result.orElse(null)
        if (!parsed.isSuccessful || unit == null) {
            log.warn("{}: left out, as it can't be parsed as Java", path)
            return emptyList()
        }
        return FileReading(path, unit).functions()
    }

    /** Something an annotation says that can't be worked out, which leaves its function out. */
    private class Unresolved(val what: String) : Exception(what)

    private inner class FileReading(private val path: String, private val unit: CompilationUnit) {
        // String constants this file defines, by simple name and by Class.NAME.
        private val constants: Map<String, Expression> = buildMap {
            unit.findAll(FieldDeclaration::class.java).forEach { field ->
                val owner = (field.parentNode.orElse(null) as? ClassOrInterfaceDeclaration)?.nameAsString
                field.variables.forEach { variable ->
                    variable.initializer.ifPresent { value ->
                        put(variable.nameAsString, value)
                        owner?.let { put("$it.${variable.nameAsString}", value) }
                    }
                }
            }
        }

        private val standardTypesImported: (String) -> Boolean = run {
            val imports = unit.imports.filter { it.isStatic && it.nameAsString.startsWith(STANDARD_TYPES_CLASS) }
            val all = imports.any { it.isAsterisk && it.nameAsString == STANDARD_TYPES_CLASS }
            val named = imports.filter { !it.isAsterisk }.map { it.nameAsString.substringAfterLast('.') }.toSet()
            return@run { name: String -> all || name in named }
        }

        fun functions(): List<FunctionDefinition> =
            unit.findAll(ClassOrInterfaceDeclaration::class.java).flatMap { cls ->
                buildList {
                    val classScalar = cls.annotation("ScalarFunction")
                    for (method in cls.methods) {
                        val own = method.annotation("ScalarFunction")
                        when {
                            own != null -> addAll(attempt(method) { scalar(method, own, method.nameAsString, cls) })
                            classScalar != null && method.annotation("SqlType") != null ->
                                addAll(attempt(method) { scalar(method, classScalar, cls.nameAsString, cls) })
                        }
                    }
                    cls.annotation("AggregationFunction")?.let { addAll(attempt(cls) { aggregate(cls, it) }) }
                    windowSignatures(cls).forEach { addAll(attempt(it) { window(cls, it) }) }
                }
            }

        /** What [read] gives, or nothing, logged, if something in it can't be worked out. */
        private fun attempt(at: Node, read: () -> List<FunctionDefinition>): List<FunctionDefinition> = try {
            read()
        } catch (e: Unresolved) {
            log.warn("{}:{}: left out a function, as its {} can't be worked out", path, line(at), e.what)
            emptyList()
        }

        private fun scalar(
            method: MethodDeclaration,
            annotation: AnnotationExpr,
            defaultName: String,
            cls: ClassOrInterfaceDeclaration,
        ): List<FunctionDefinition> {
            if (annotation.flag("hidden", default = false)) return emptyList()
            val returns = method.annotation("SqlType") ?: throw Unresolved("result type")
            return listOf(
                FunctionDefinition(
                    name = name(annotation, defaultName),
                    kind = FunctionKind.SCALAR,
                    aliases = aliases(annotation),
                    description = description(method) ?: description(cls),
                    arguments = arguments(method),
                    returns = FunctionResult(type(returns, "result type"), method.annotation("SqlNullable") != null),
                    deterministic = annotation.flag("deterministic", default = true),
                    path = path,
                    line = line(method),
                )
            )
        }

        private fun aggregate(cls: ClassOrInterfaceDeclaration, annotation: AnnotationExpr): List<FunctionDefinition> {
            if (annotation.flag("hidden", default = false)) return emptyList()
            val name = name(annotation, cls.nameAsString)
            val aliases = aliases(annotation)
            val output = cls.methods.firstNotNullOfOrNull { it.annotation("OutputFunction") }
                ?: throw Unresolved("result type")
            // An aggregate's result is null when it has no input to aggregate.
            val returns = FunctionResult(type(output, "result type"), nullable = true)
            val classDescription = description(cls)
            return cls.methods.filter { it.annotation("InputFunction") != null }.map { input ->
                FunctionDefinition(
                    name, FunctionKind.AGGREGATE, aliases, description(input) ?: classDescription,
                    arguments(input), returns, deterministic = true, path, line(input),
                )
            }
        }

        private fun windowSignatures(cls: ClassOrInterfaceDeclaration): List<AnnotationExpr> =
            listOfNotNull(cls.annotation("WindowFunctionSignature")) +
                cls.annotation("WindowFunctionSignatures")?.member("value").let { value ->
                    when (value) {
                        is ArrayInitializerExpr -> value.values.filterIsInstance<AnnotationExpr>()
                        is AnnotationExpr -> listOf(value)
                        else -> emptyList()
                    }
                }

        private fun window(cls: ClassOrInterfaceDeclaration, signature: AnnotationExpr): List<FunctionDefinition> {
            val name = signature.member("name")?.let { string(it, "name") }?.takeIf { it.isNotEmpty() }
                ?: throw Unresolved("name")
            val returns = signature.member("returnType")?.let { string(it, "result type") } ?: throw Unresolved("result type")
            val arguments = signature.member("argumentTypes")?.let { strings(it, "argument types") }.orEmpty()
            // Window functions are given nulls, and give them, as their input allows.
            return listOf(
                FunctionDefinition(
                    name.lowercase(), FunctionKind.WINDOW, aliases = emptyList(), description(cls),
                    arguments.map { FunctionArgument(name = null, type = it, nullable = true) },
                    FunctionResult(returns, nullable = true), deterministic = true, path, line(signature),
                )
            )
        }

        private fun name(annotation: AnnotationExpr, default: String): String =
            (annotation.member("value")?.let { string(it, "name") }?.takeIf { it.isNotEmpty() } ?: snakeCase(default)).lowercase()

        private fun aliases(annotation: AnnotationExpr): List<String> =
            annotation.member("alias")?.let { strings(it, "alias") }.orEmpty().map { it.lowercase() }.sorted()

        private fun description(node: NodeWithAnnotations<*>): String? =
            node.annotation("Description")?.member("value")?.let { string(it, "description") }

        private fun arguments(method: MethodDeclaration): List<FunctionArgument> =
            method.parameters.mapNotNull { parameter ->
                val type = parameter.annotation("SqlType") ?: return@mapNotNull null
                FunctionArgument(parameter.nameAsString, type(type, "argument type"), parameter.annotation("SqlNullable") != null)
            }

        private fun type(annotation: AnnotationExpr, what: String): String =
            annotation.member("value")?.let { string(it, what) }?.takeIf { it.isNotEmpty() } ?: throw Unresolved(what)

        private fun strings(expression: Expression, what: String): List<String> = when (expression) {
            is ArrayInitializerExpr -> expression.values.map { string(it, what) }
            else -> listOf(string(expression, what))
        }

        private fun string(expression: Expression, what: String, seen: Set<String> = emptySet()): String = when (expression) {
            is StringLiteralExpr -> expression.asString() // escapes undone
            is TextBlockLiteralExpr -> expression.asString()
            is EnclosedExpr -> string(expression.inner, what, seen)
            is BinaryExpr -> {
                if (expression.operator != BinaryExpr.Operator.PLUS) throw Unresolved(what)
                string(expression.left, what, seen) + string(expression.right, what, seen)
            }
            is NameExpr -> constant(expression.nameAsString, what, seen)
                ?: STANDARD_TYPES[expression.nameAsString]?.takeIf { standardTypesImported(expression.nameAsString) }
                ?: throw Unresolved(what)
            is FieldAccessExpr -> {
                val scope = expression.scope.toString()
                if (scope == "StandardTypes" || scope == STANDARD_TYPES_CLASS) {
                    STANDARD_TYPES[expression.nameAsString] ?: throw Unresolved(what)
                } else {
                    constant("${scope.substringAfterLast('.')}.${expression.nameAsString}", what, seen) ?: throw Unresolved(what)
                }
            }
            else -> throw Unresolved(what)
        }

        private fun constant(name: String, what: String, seen: Set<String>): String? {
            val value = constants[name] ?: return null
            if (name in seen) throw Unresolved(what)
            return string(value, what, seen + name)
        }

        private fun line(node: Node) = node.begin.map { it.line }.orElse(1)
    }

    private companion object {
        const val STANDARD_TYPES_CLASS = "io.trino.spi.type.StandardTypes"

        /** The values of `io.trino.spi.type.StandardTypes`, fixed by Trino's SPI. */
        val STANDARD_TYPES = mapOf(
            "BIGINT" to "bigint",
            "INTEGER" to "integer",
            "SMALLINT" to "smallint",
            "TINYINT" to "tinyint",
            "BOOLEAN" to "boolean",
            "DATE" to "date",
            "DECIMAL" to "decimal",
            "REAL" to "real",
            "DOUBLE" to "double",
            "HYPER_LOG_LOG" to "HyperLogLog",
            "QDIGEST" to "qdigest",
            "TDIGEST" to "tdigest",
            "P4_HYPER_LOG_LOG" to "P4HyperLogLog",
            "INTERVAL_DAY_TO_SECOND" to "interval day to second",
            "INTERVAL_YEAR_TO_MONTH" to "interval year to month",
            "TIMESTAMP" to "timestamp",
            "TIMESTAMP_WITH_TIME_ZONE" to "timestamp with time zone",
            "TIME" to "time",
            "TIME_WITH_TIME_ZONE" to "time with time zone",
            "VARBINARY" to "varbinary",
            "VARCHAR" to "varchar",
            "CHAR" to "char",
            "ROW" to "row",
            "ARRAY" to "array",
            "MAP" to "map",
            "JSON" to "json",
            "IPADDRESS" to "ipaddress",
            "GEOMETRY" to "Geometry",
            "SPHERICAL_GEOGRAPHY" to "SphericalGeography",
            "BING_TILE" to "BingTile",
            "KDB_TREE" to "KdbTree",
            "COLOR" to "color",
            "UUID" to "uuid",
        )

        /** A Java name as Trino names functions after it: `levenshteinRatio` → `levenshtein_ratio`. */
        fun snakeCase(name: String): String = buildString {
            name.forEachIndexed { i, c ->
                if (c.isUpperCase() && i > 0) append('_')
                append(c.lowercaseChar())
            }
        }

        fun NodeWithAnnotations<*>.annotation(simpleName: String): AnnotationExpr? =
            annotations.firstOrNull { it.nameAsString.substringAfterLast('.') == simpleName }

        /** The value of [name] in an annotation, `value` being a single member's. */
        fun AnnotationExpr.member(name: String): Expression? = when (this) {
            is SingleMemberAnnotationExpr -> memberValue.takeIf { name == "value" }
            is NormalAnnotationExpr -> pairs.firstOrNull { it.nameAsString == name }?.value
            else -> null
        }

        fun AnnotationExpr.flag(name: String, default: Boolean): Boolean = when (val value = member(name)) {
            null -> default
            is BooleanLiteralExpr -> value.value
            else -> throw Unresolved(name)
        }
    }
}
