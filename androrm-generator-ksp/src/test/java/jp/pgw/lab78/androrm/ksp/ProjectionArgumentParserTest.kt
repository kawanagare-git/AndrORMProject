package jp.pgw.lab78.androrm.ksp

import com.google.devtools.ksp.processing.CodeGenerator
import com.google.devtools.ksp.processing.KSPLogger
import com.google.devtools.ksp.processing.SymbolProcessorEnvironment
import com.google.devtools.ksp.symbol.KSAnnotation
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSName
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.KSValueArgument
import jp.pgw.lab78.androrm.common.EntityConstants.DMLInterfaceEnum
import jp.pgw.lab78.androrm.common.database.columns.base.AndrOrmValueType
import jp.pgw.lab78.androrm.common.database.function.ColumnFunction
import jp.pgw.lab78.androrm.ksp.logging.CreateLogger
import jp.pgw.lab78.androrm.ksp.projectoin.ProjectionArgumentParser
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.lang.reflect.Proxy

/** KSP のバージョンにかかわらず、同じ Projection 定義に解決されることを確認する。 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ProjectionArgumentParserTest {
    /** 列挙定数を表すシンボルの形式。 */
    enum class Format { KSP1, KSP2 }

    private lateinit var parser: ProjectionArgumentParser

    /** パーサーが委譲するロガーをテスト用に初期化する。 */
    @BeforeAll
    fun setUp() {
        CreateLogger.initialize(
            SymbolProcessorEnvironment(
                mapOf("androrm.moduleDir" to "build/projection-argument-parser"),
                KotlinVersion.CURRENT,
                symbol<CodeGenerator>(),
                symbol<KSPLogger>("warn" to Unit, "error" to Unit),
            ),
        )
        parser = ProjectionArgumentParser()
    }

    /** 関数と型ヒントを解決し、列名、別名、非表示指定を維持する。 */
    @ParameterizedTest
    @EnumSource(Format::class)
    fun resolvesFunctionAndReturnHint(format: Format) {
        val function = parseFunction(
            "function" to format.entry("COUNT"),
            "returnHint" to format.entry("LONG"),
            "args" to listOf("id"),
            "alias" to "row_count",
            "hideFromSelect" to true,
        )
        assertEquals(ColumnFunction.COUNT, function.function)
        assertEquals(AndrOrmValueType.LONG, function.returnHint)
        assertArrayEquals(arrayOf("id"), function.args)
        assertEquals("row_count", function.alias)
        assertTrue(function.hideFromSelect)
    }

    /** 手書きの式と明示された BLOB 型を維持する。 */
    @ParameterizedTest
    @EnumSource(Format::class)
    fun preservesRawExpressionAndBlobHint(format: Format) {
        val function = parseFunction(
            "function" to format.entry("CUSTOM"),
            "raw" to "zeroblob(4)",
            "returnHint" to format.entry("BYTE_ARRAY"),
        )
        assertEquals("zeroblob(4)", function.raw)
        assertEquals(AndrOrmValueType.BYTE_ARRAY, function.returnHint)
    }

    /** 型ヒントの省略時は自動推論に委ねる。 */
    @ParameterizedTest
    @EnumSource(Format::class)
    fun defaultsMissingHintToAuto(format: Format) {
        val function = parseFunction("function" to format.entry("COUNT_ALL"))
        assertEquals(ColumnFunction.COUNT_ALL, function.function)
        assertEquals(AndrOrmValueType.AUTO, function.returnHint)
    }

    /** 未定義の関数を CUSTOM として処理しない。 */
    @ParameterizedTest
    @EnumSource(Format::class)
    fun rejectsUnknownFunction(format: Format) {
        assertThrows(IllegalArgumentException::class.java) {
            parseFunction("function" to format.entry("UNKNOWN_FUNCTION"))
        }
    }

    /** 未定義の型ヒントを AUTO として処理しない。 */
    @ParameterizedTest
    @EnumSource(Format::class)
    fun rejectsUnknownHint(format: Format) {
        assertThrows(IllegalArgumentException::class.java) {
            parseFunction(
                "function" to format.entry("CUSTOM"),
                "raw" to "1",
                "returnHint" to format.entry("UNKNOWN_TYPE"),
            )
        }
    }

    /** サブパッケージは既存の形式と指定順を維持し、未定義の名前を除外する。 */
    @Test
    fun preservesSubPackages() {
        val values = listOf(
            Format.KSP1.entry("SELECT"), Format.KSP2.entry("INSERT"), "UPDATE", "INVALID", DMLInterfaceEnum.DELETE,
        )
        val result = parser.parse(annotation("andrOrmSubPackage" to values))
        assertEquals(
            listOf(DMLInterfaceEnum.SELECT, DMLInterfaceEnum.INSERT, DMLInterfaceEnum.UPDATE, DMLInterfaceEnum.DELETE),
            result.andrOrmSubPackages,
        )
    }

    /** 関数を一つだけ含む Projection を解析する。 */
    private fun parseFunction(vararg arguments: Pair<String, Any>) =
        parser.parse(annotation("functions" to listOf(annotation(*arguments)))).functions.single()

    /** KSP1 は型を介し、KSP2 は列挙定数の宣言を直接渡す。 */
    private fun Format.entry(name: String): Any {
        val declaration = symbol<KSClassDeclaration>("getSimpleName" to symbol<KSName>("asString" to name))
        return if (this == Format.KSP1) symbol<KSType>("getDeclaration" to declaration) else declaration
    }

    /** 名前付き引数からアノテーションを組み立てる。 */
    private fun annotation(vararg arguments: Pair<String, Any>): KSAnnotation {
        val values = arguments.map { (name, value) ->
            symbol<KSValueArgument>("getName" to symbol<KSName>("asString" to name), "getValue" to value)
        }
        return symbol("getArguments" to values)
    }

    /** 使用する KSP API の戻り値を指定し、未設定の呼び出しは検証エラーにする。 */
    private inline fun <reified T> symbol(vararg methods: Pair<String, Any>): T {
        val type = T::class.java
        val values = mapOf(*methods)
        return type.cast(Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { proxy, method, args ->
            when (method.name) {
                "toString" -> type.simpleName
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.firstOrNull()
                else -> values.getValue(method.name)
            }
        })
    }
}
