package codesource

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// docs/features/020-oracle-functions.md: Which files are read, Which functions are found
class OracleFunctionReaderTest {
    private val reader = OracleFunctionReader()
    private val logs = LogCapture()

    @AfterTest
    fun tearDown() = logs.close()

    private fun read(sql: String, path: String = "db/changelog/functions.sql") = reader.read(path, sql.trimIndent())

    /** A function as `schema.package.name(argument type, ...) -> type`, leaving out what's null. */
    private fun FunctionDefinition.signature(): String {
        val qualified = listOfNotNull(schema, packageName, name).joinToString(".")
        val arguments = arguments.joinToString { "${it.name} ${it.type}${if (it.optional) " = ?" else ""}" }
        return "$qualified($arguments) -> ${returns.type}"
    }

    private fun signatures(sql: String) = read(sql).map { it.signature() }

    private fun assertLogged(vararg parts: String) =
        assertTrue(logs.messages.any { message -> parts.all { it in message } }, logs.messages.toString())

    @Test
    fun `reads every file, whatever it's called`() {
        for (path in listOf("db/changelog/001.sql", "plsql/str_utils.pks", "plsql/str_utils.fnc", "changelog.xml", "NOTES")) {
            assertTrue(reader.reads(path), path)
        }
    }

    @Test
    fun `a standalone PL-SQL function, with its schema, arguments, result and the line CREATE is on`() {
        val (function) = read(
            """
            --liquibase formatted sql

            --changeset dba:1
            CREATE OR REPLACE FUNCTION analytics.initcap_words (p_text IN VARCHAR2, p_max NUMBER)
              RETURN VARCHAR2
            IS
            BEGIN
              RETURN INITCAP(p_text);
            END;
            /
            """
        )

        assertEquals(
            FunctionDefinition(
                name = "initcap_words",
                kind = FunctionKind.SCALAR,
                aliases = emptyList(),
                description = null,
                arguments = listOf(
                    FunctionArgument("p_text", "VARCHAR2", nullable = true, optional = false),
                    FunctionArgument("p_max", "NUMBER", nullable = true, optional = false),
                ),
                returns = FunctionResult("VARCHAR2", nullable = true),
                deterministic = false,
                path = "db/changelog/functions.sql",
                line = 4,
                schema = "analytics",
                packageName = null,
                replaceable = function.replaceable,
            ),
            function,
        )
    }

    @Test
    fun `CREATE may leave out OR REPLACE, and say EDITIONABLE or NONEDITIONABLE`() {
        assertEquals(
            listOf("a() -> NUMBER", "b() -> NUMBER", "c() -> number"),
            signatures(
                """
                CREATE FUNCTION a RETURN NUMBER IS BEGIN RETURN 1; END;
                /
                CREATE OR REPLACE EDITIONABLE FUNCTION b RETURN NUMBER IS BEGIN RETURN 1; END;
                /
                create noneditionable function c return number is begin return 1; end;
                /
                """
            ),
        )
    }

    @Test
    fun `a function without arguments`() {
        assertEquals(listOf("now_utc() -> DATE"), signatures("CREATE FUNCTION now_utc RETURN DATE IS BEGIN RETURN SYSDATE; END;"))
    }

    @Test
    fun `a Java call specification`() {
        assertEquals(
            listOf("analytics.reverse_str(s VARCHAR2) -> VARCHAR2"),
            signatures(
                """
                CREATE OR REPLACE FUNCTION analytics.reverse_str (s VARCHAR2) RETURN VARCHAR2
                AS LANGUAGE JAVA
                  NAME 'com.example.StrUtil.reverse(java.lang.String) return java.lang.String';
                """
            ),
        )
    }

    @Test
    fun `an external function`() {
        assertEquals(
            listOf("crc32(s VARCHAR2) -> PLS_INTEGER"),
            signatures(
                """
                CREATE FUNCTION crc32 (s VARCHAR2) RETURN PLS_INTEGER
                AS EXTERNAL LIBRARY checksums NAME "crc32" LANGUAGE C PARAMETERS (s STRING);
                """
            ),
        )
    }

    @Test
    fun `the functions a package specification declares, with its schema and name, each at its FUNCTION's line`() {
        val functions = read(
            """
            CREATE OR REPLACE PACKAGE analytics.order_utils AUTHID DEFINER AS
              c_cancelled CONSTANT VARCHAR2(10) := 'CANCELLED';

              FUNCTION latest_status (p_order_id NUMBER) RETURN VARCHAR2;

              FUNCTION is_open (p_status VARCHAR2) RETURN NUMBER;
            END order_utils;
            /
            """
        )

        assertEquals(
            listOf("analytics.order_utils.latest_status(p_order_id NUMBER) -> VARCHAR2", "analytics.order_utils.is_open(p_status VARCHAR2) -> NUMBER"),
            functions.map { it.signature() },
        )
        assertEquals(listOf(4, 6), functions.map { it.line })
    }

    @Test
    fun `a package specification's other declarations don't end it early`() {
        assertEquals(
            listOf("p.before() -> NUMBER", "p.after() -> NUMBER"),
            signatures(
                """
                CREATE PACKAGE p IS
                  FUNCTION before RETURN NUMBER;
                  TYPE ids IS TABLE OF NUMBER;
                  CURSOR open_orders (p_since DATE) IS
                    SELECT CASE WHEN status = 'END' THEN 0 ELSE 1 END AS state FROM orders;
                  PRAGMA RESTRICT_REFERENCES (before, WNDS);
                  FUNCTION after RETURN NUMBER;
                END;
                """
            ),
        )
    }

    @Test
    fun `package bodies aren't read`() {
        assertEquals(
            emptyList(),
            signatures(
                """
                CREATE OR REPLACE PACKAGE BODY analytics.order_utils AS
                  FUNCTION normalise (p_status VARCHAR2) RETURN VARCHAR2 IS
                  BEGIN
                    RETURN UPPER(p_status);
                  END;
                END;
                """
            ),
        )
    }

    @Test
    fun `procedures aren't listed`() {
        assertEquals(
            listOf("p.f() -> NUMBER"),
            signatures(
                """
                CREATE PROCEDURE close_order (p_order_id NUMBER) IS BEGIN NULL; END;
                /
                CREATE PACKAGE p AS
                  PROCEDURE close_order (p_order_id NUMBER);
                  FUNCTION f RETURN NUMBER;
                END;
                """
            ),
        )
    }

    @Test
    fun `functions with an OUT or IN OUT argument aren't listed`() {
        assertEquals(
            listOf("p.kept(a VARCHAR2) -> NUMBER"),
            signatures(
                """
                CREATE FUNCTION split (s IN VARCHAR2, rest OUT VARCHAR2) RETURN VARCHAR2 IS BEGIN RETURN s; END;
                /
                CREATE PACKAGE p AS
                  FUNCTION bump (n IN OUT NUMBER) RETURN NUMBER;
                  FUNCTION fill (s OUT NOCOPY VARCHAR2) RETURN NUMBER;
                  FUNCTION kept (a VARCHAR2) RETURN NUMBER;
                END;
                """
            ),
        )
    }

    @Test
    fun `names are lower case, without quotes`() {
        assertEquals(
            listOf("analytics.reverse_str() -> VARCHAR2", "my pkg.my fn() -> NUMBER"),
            signatures(
                """
                CREATE FUNCTION "Analytics"."REVERSE_STR" RETURN VARCHAR2 IS BEGIN RETURN NULL; END;
                /
                CREATE PACKAGE "My Pkg" AS
                  FUNCTION "My Fn" RETURN NUMBER;
                END;
                """
            ),
        )
    }

    @Test
    fun `a schema written as a Liquibase property is null, and logged once`() {
        val functions = read(
            """
            CREATE OR REPLACE FUNCTION ${'$'}{schema}.mask_email (p_email VARCHAR2) RETURN VARCHAR2 IS BEGIN RETURN p_email; END;
            /
            CREATE OR REPLACE PACKAGE ${'$'}{schema}.p AS
              FUNCTION f RETURN NUMBER;
            END;
            /
            CREATE FUNCTION "${'$'}{schema}".quoted RETURN NUMBER IS BEGIN RETURN 1; END;
            """
        )

        assertEquals(
            listOf("mask_email(p_email VARCHAR2) -> VARCHAR2", "p.f() -> NUMBER", "quoted() -> NUMBER"),
            functions.map { it.signature() },
        )
        assertEquals(1, logs.messages.count { "Liquibase property" in it }, logs.messages.toString())
        assertLogged("db/changelog/functions.sql:1", "Liquibase property")
    }

    @Test
    fun `arguments' types are as written, without IN or NOCOPY, and a default makes one optional`() {
        assertEquals(
            listOf(
                "f(a orders.status%TYPE, b TIMESTAMP WITH TIME ZONE, c VARCHAR2 = ?, d NUMBER = ?) -> orders.status%TYPE",
            ),
            signatures(
                """
                CREATE FUNCTION f (
                  a IN orders.status%TYPE,
                  b IN   TIMESTAMP   WITH TIME ZONE,
                  c IN VARCHAR2 DEFAULT 'a, b',
                  d NUMBER := TRUNC(SYSDATE - 1)
                ) RETURN orders.status%TYPE IS BEGIN RETURN NULL; END;
                """
            ),
        )
    }

    @Test
    fun `every argument and result may be null`() {
        val (function) = read("CREATE FUNCTION f (a NUMBER) RETURN NUMBER IS BEGIN RETURN a; END;")

        assertTrue(function.arguments.single().nullable)
        assertTrue(function.returns.nullable)
    }

    @Test
    fun `deterministic when it says so`() {
        val functions = read(
            """
            CREATE FUNCTION a RETURN NUMBER DETERMINISTIC IS BEGIN RETURN 1; END;
            /
            CREATE FUNCTION b RETURN NUMBER PARALLEL_ENABLE RESULT_CACHE IS BEGIN RETURN 1; END;
            /
            CREATE PACKAGE p AS
              FUNCTION c RETURN NUMBER DETERMINISTIC;
            END;
            """
        )

        assertEquals(listOf(true, false, true), functions.map { it.deterministic })
    }

    @Test
    fun `an aggregate is declared AGGREGATE USING, and anything else is scalar`() {
        val functions = read(
            """
            CREATE OR REPLACE FUNCTION analytics.median_str (s VARCHAR2) RETURN VARCHAR2
              PARALLEL_ENABLE AGGREGATE USING median_str_impl;
            /
            CREATE FUNCTION plain RETURN NUMBER IS BEGIN RETURN 1; END;
            """
        )

        assertEquals(listOf("median_str" to FunctionKind.AGGREGATE, "plain" to FunctionKind.SCALAR), functions.map { it.name to it.kind })
    }

    @Test
    fun `pipelined functions aren't listed`() {
        assertEquals(
            emptyList(),
            signatures("CREATE FUNCTION days (n NUMBER) RETURN date_list PIPELINED IS BEGIN NULL; END;"),
        )
    }

    @Test
    fun `definitions in comments, strings and Liquibase rollbacks aren't read`() {
        assertEquals(
            listOf("kept() -> NUMBER"),
            signatures(
                """
                --changeset dba:1
                -- CREATE FUNCTION in_line_comment RETURN NUMBER IS BEGIN RETURN 1; END;
                /* CREATE FUNCTION in_block_comment RETURN NUMBER IS BEGIN RETURN 1; END; */
                CREATE FUNCTION kept RETURN NUMBER IS
                BEGIN
                  EXECUTE IMMEDIATE 'CREATE FUNCTION in_string RETURN NUMBER IS BEGIN RETURN 1; END;';
                  EXECUTE IMMEDIATE q'[CREATE FUNCTION in_q_string RETURN VARCHAR2 IS BEGIN RETURN 'x'; END;]';
                  RETURN 1;
                END;
                /
                --rollback CREATE FUNCTION in_rollback RETURN NUMBER IS BEGIN RETURN 0; END;
                --rollback DROP FUNCTION kept;
                """
            ),
        )
    }

    @Test
    fun `a definition that can't be read is left out and logged, and the rest of the file is read`() {
        val functions = read(
            """
            CREATE FUNCTION unclosed (a NUMBER RETURN NUMBER IS BEGIN RETURN 1; END;
            /
            CREATE FUNCTION no_result (a NUMBER) IS BEGIN RETURN 1; END;
            /
            CREATE PACKAGE p AS
              FUNCTION also_unclosed (a NUMBER RETURN NUMBER;
              FUNCTION fine RETURN NUMBER;
            END;
            /
            CREATE FUNCTION after RETURN NUMBER IS BEGIN RETURN 1; END;
            """,
            path = "db/odd.sql",
        )

        assertEquals(listOf("p.fine() -> NUMBER", "after() -> NUMBER"), functions.map { it.signature() })
        assertLogged("db/odd.sql:1", "argument list")
        assertLogged("db/odd.sql:3", "result type")
        assertLogged("db/odd.sql:6", "argument list")
    }

    @Test
    fun `a package specification that doesn't end is left out and logged`() {
        val functions = read(
            """
            CREATE PACKAGE p AS
              FUNCTION f RETURN NUMBER;
            """,
            path = "db/odd.sql",
        )

        assertEquals(emptyList(), functions)
        assertLogged("db/odd.sql:1", "package")
    }

    // Whole files, as a Liquibase-deployed repository might hold them.

    private fun example(name: String) = reader.read("db/changelog/$name", javaClass.getResource("/function-sources/oracle/$name")!!.readText())

    @Test
    fun `a Liquibase changelog of standalone functions`() {
        val functions = example("str_utils.sql")

        assertEquals(
            listOf(
                "analytics.reverse_str(s VARCHAR2) -> VARCHAR2",
                "analytics.initcap_words(p_text VARCHAR2, p_delimiters VARCHAR2 = ?) -> VARCHAR2",
                "mask_email(p_email VARCHAR2) -> VARCHAR2",
            ),
            functions.map { it.signature() },
        )
        assertEquals(listOf(true, false, false), functions.map { it.deterministic })
        assertEquals(listOf(5, 18, 34), functions.map { it.line })
    }

    @Test
    fun `a package specification, with an overload, a procedure and a function SQL can't call`() {
        val functions = example("order_utils.pks")

        assertEquals(
            listOf(
                "analytics.order_utils.latest_status(p_order_id orders.order_id%TYPE) -> orders.status%TYPE",
                "analytics.order_utils.latest_status(p_order_id orders.order_id%TYPE, p_as_of TIMESTAMP WITH TIME ZONE = ?) -> orders.status%TYPE",
                "analytics.order_utils.is_open(p_status VARCHAR2) -> NUMBER",
            ),
            functions.map { it.signature() },
        )
        assertEquals(listOf(true, false, false), functions.map { it.deterministic })
    }

    @Test
    fun `its package body`() {
        assertEquals(emptyList(), example("order_utils.pkb"))
    }
}
