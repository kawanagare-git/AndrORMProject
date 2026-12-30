package jp.pgw.lab78.androrm.ksp

import com.google.devtools.ksp.processing.KSPLogger
import com.google.devtools.ksp.processing.SymbolProcessorEnvironment
import com.squareup.kotlinpoet.AnnotationSpec
import com.squareup.kotlinpoet.ClassName
import jp.pgw.lab78.androrm.common.logging.LogLevel
import jp.pgw.lab78.androrm.common.logging.interfaces.LoggerLike
import jp.pgw.lab78.androrm.ksp.helper.AnnotationHelper
import jp.pgw.lab78.androrm.ksp.logging.CompositeLogger
import jp.pgw.lab78.androrm.ksp.logging.CreateLogger
import jp.pgw.lab78.androrm.ksp.logging.FileDelegatingLogger
import jp.pgw.lab78.androrm.ksp.logging.KspDelegatingLogger
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.NullAndEmptySource
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.verifyNoMoreInteractions
import org.mockito.kotlin.whenever
import java.nio.file.Files
import java.nio.file.Path

/** 配布版では利用者に必要な診断だけが出力されることを確認する。 */
class KspDiagnosticLoggerTest {
    private val console = mock<KSPLogger>()

    /** ロガーが診断の補足引数やトレース値を文字列化した場合は失敗させる。 */
    private val internalValue = object {
        /** 内部情報の意図しない参照を検出する。 */
        override fun toString(): String = error("内部情報をログ用に文字列化している")
    }

    /** 実際の KSP 初期化と同じ設定経路を使う。 */
    private fun initialize(options: Map<String, String>): LoggerLike {
        val environment = mock<SymbolProcessorEnvironment>()
        whenever(environment.logger).thenReturn(console)
        whenever(environment.options).thenReturn(options)
        CreateLogger.initialize(environment)
        return CreateLogger.logger
    }

    /** 診断以外の出力経路をすべて呼ぶ。 */
    private fun exerciseInternalLogs(logger: LoggerLike) {
        logger.logInfo("内部情報", internalValue)
        logger.logInfoEntered("開始")
        logger.logInfoExiting("終了")
        logger.logDebug("内部情報", internalValue)
        logger.logTraceEntered(internalValue)
        logger.logTraceExiting(internalValue)
    }

    /** 未指定・空文字・空白ではファイル出力を行わず、必要な診断を KSP に通知する。 */
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = ["   ", "\t"])
    fun missingDirectoryKeepsDiagnosticsOnly(moduleDir: String?) {
        val options = moduleDir?.let { mapOf("androrm.moduleDir" to it) }.orEmpty()
        initialize(options).use {
            exerciseInternalLogs(it)
            verifyNoInteractions(console)
            it.logWarning("定義の警告", internalValue)
            it.logError("定義の誤り", internalValue)
        }
        verify(console).warn("[AndrORM-KSP] WARN: 定義の警告")
        verify(console).error("[AndrORM-KSP] ERROR: 定義の誤り")
        verifyNoMoreInteractions(console)
    }

    /** 空のモジュール名を基準にサブディレクトリへ書き込まない。 */
    @Test
    fun blankModuleDoesNotUseSubdirectories(@TempDir directory: Path) {
        CompositeLogger(console, LogLevel.TRACE, "", directory.toString()).use {
            it.logError("設定の誤り")
        }
        assertFalse(Files.exists(directory.resolve("AndrORM_KSP.log")))
        verify(console).error("[AndrORM-KSP] ERROR: 設定の誤り")
        verifyNoMoreInteractions(console)
    }

    /** 詳細レベルを指定しても正常時は無出力で、問題発生時にだけ診断を記録する。 */
    @ParameterizedTest
    @ValueSource(strings = ["TRACE", "debug", "INFO", "WARN", "ERROR"])
    fun onlyDiagnosticsReachBothDestinations(level: String, @TempDir directory: Path) {
        val options = mapOf(
            "androrm.androidTest" to "true",
            "androrm.moduleDir" to directory.toString(),
            "androrm.ksp.consoleLogLevel" to level
        )
        initialize(options).use {
            exerciseInternalLogs(it)
            verifyNoInteractions(console)
            assertFalse(Files.exists(directory.resolve("build")))
            it.logWarning("定義の警告", internalValue)
            it.logError("定義の誤り", internalValue)
            exerciseInternalLogs(it)
        }
        val warning = "[AndrORM-KSP] WARN: 定義の警告"
        val error = "[AndrORM-KSP] ERROR: 定義の誤り"
        verify(console).warn(warning)
        verify(console).error(error)
        verifyNoMoreInteractions(console)
        assertEquals(listOf(warning, error), Files.readAllLines(directory.resolve("build/logs/AndrORM_KSP.log")))
    }

    /** 次の処理で出力先を省略した場合は、前のモジュールに追記しない。 */
    @Test
    fun reinitializingWithoutDirectoryDoesNotReusePreviousFile(@TempDir directory: Path) {
        initialize(mapOf("androrm.moduleDir" to directory.toString())).use {
            it.logWarning("最初の警告")
        }
        initialize(mapOf("androrm.ksp.consoleLogLevel" to "TRACE")).use {
            exerciseInternalLogs(it)
            it.logError("次のエラー", internalValue)
        }
        val warning = "[AndrORM-KSP] WARN: 最初の警告"
        assertEquals(listOf(warning), Files.readAllLines(directory.resolve("build/logs/AndrORM_KSP.log")))
        verify(console).warn(warning)
        verify(console).error("[AndrORM-KSP] ERROR: 次のエラー")
        verifyNoMoreInteractions(console)
    }

    /** 不正な設定値や出力先パスを配布版のファイルにもコンソールにも残さない。 */
    @Test
    fun invalidLevelWritesOnlyTheDiagnostic(@TempDir directory: Path) {
        val options = mapOf(
            "androrm.moduleDir" to directory.toString(),
            "androrm.ksp.consoleLogLevel" to "sensitive-value",
        )
        initialize(options).use { exerciseInternalLogs(it) }
        val expected = "[AndrORM-KSP] ERROR: Invalid androrm.ksp.consoleLogLevel. Use ERROR, WARN, INFO, DEBUG or TRACE."
        verify(console).error(expected)
        verifyNoMoreInteractions(console)
        assertEquals(listOf(expected), Files.readAllLines(directory.resolve("build/logs/AndrORM_KSP.log")))
    }

    /** 各出力先を直接利用してもデバッグ・トレースを復活させない。 */
    @Test
    fun directLoggersIgnoreInternalEvents(@TempDir directory: Path) {
        val file = directory.resolve("AndrORM_KSP.log")
        KspDelegatingLogger(console, LogLevel.TRACE).use { exerciseInternalLogs(it) }
        FileDelegatingLogger(file).use { exerciseInternalLogs(it) }
        verifyNoInteractions(console)
        assertFalse(Files.exists(file))
    }

    /** 誤った設定値そのものは表示せず、修正対象のオプションを通知する。 */
    @Test
    fun invalidLevelDoesNotEchoConfiguredValue() {
        initialize(mapOf("androrm.ksp.consoleLogLevel" to "sensitive-value")).close()
        verify(console).error(
            "[AndrORM-KSP] ERROR: Invalid androrm.ksp.consoleLogLevel. Use ERROR, WARN, INFO, DEBUG or TRACE."
        )
        verifyNoMoreInteractions(console)
    }

    /** 不正なパスから例外の詳細や設定値を出力しない。 */
    @Test
    fun invalidModulePathReportsOnlyOptionName() {
        initialize(mapOf("androrm.moduleDir" to "sensitive-directory\u0000")).close()
        verify(console).error("[AndrORM-KSP] ERROR: Invalid androrm.moduleDir. Specify a valid module directory.")
        verifyNoMoreInteractions(console)
    }

    /** 出力先が通常ファイルでも元の診断を失わず、パスを含めずに障害を一度だけ通知する。 */
    @Test
    fun unavailableDirectoryPreservesBothDiagnostics(@TempDir directory: Path) {
        val blocked = Files.createFile(directory.resolve("sensitive-directory"))
        initialize(mapOf("androrm.moduleDir" to blocked.toString())).use {
            it.logWarning("定義の警告")
            it.logError("定義の誤り")
        }
        verify(console).warn("[AndrORM-KSP] WARN: 定義の警告")
        verify(console).error(
            "[AndrORM-KSP] ERROR: Cannot write the KSP log. Check androrm.moduleDir and write permissions."
        )
        verify(console).error("[AndrORM-KSP] ERROR: 定義の誤り")
        verifyNoMoreInteractions(console)
    }
}

/** 開発専用 JAR を使ってファイルとコンソールの出力を個別に検証する。 */
@Tag("developmentKsp")
class KspDevelopmentLoggerTest {
    private val console = mock<KSPLogger>()

    /** 開発プロジェクトと同じ経路でロガーを初期化する。 */
    private fun initialize(options: Map<String, String>): LoggerLike {
        val environment = mock<SymbolProcessorEnvironment>()
        whenever(environment.logger).thenReturn(console)
        whenever(environment.options).thenReturn(options)
        CreateLogger.initialize(environment)
        return CreateLogger.logger
    }

    /** コンソールのレベルにかかわらず、全レベルの詳細をファイルに残す。 */
    @ParameterizedTest
    @ValueSource(strings = ["ERROR", "WARN", "INFO", "DEBUG", "TRACE"])
    fun recordsAllLevels(level: String, @TempDir directory: Path) {
        val options = mapOf(
            "androrm.moduleDir" to directory.toString(),
            "androrm.ksp.consoleLogLevel" to level
        )
        initialize(options).use {
            it.logTraceEntered("入力値", 123)
            it.logInfoEntered("解析")
            it.logInfo("情報", "補足")
            it.logDebug("変換", "変換前", "変換後")
            it.logInfoExiting("解析")
            it.logTraceExiting("戻り値")
            it.logWarning("警告", "警告詳細")
            it.logError("エラー", "エラー詳細")
        }
        val lines = Files.readAllLines(directory.resolve("build/logs/AndrORM_KSP.log"))
        assertEquals(8, lines.size)
        assertTrue(lines.all { it.contains("method: recordsAllLevels:") })
        assertTrue(lines[0].contains("TRACE:") && lines[0].contains("Entered: 入力値, 123"))
        assertTrue(lines[1].contains("INFO:") && lines[1].endsWith("解析: Entered"))
        assertTrue(lines[2].endsWith("情報: 補足"))
        assertTrue(lines[3].contains("DEBUG:") && lines[3].endsWith("変換: 変換前, 変換後"))
        assertTrue(lines[4].endsWith("解析: Exiting"))
        assertTrue(lines[5].contains("TRACE:") && lines[5].endsWith("Exiting: 戻り値"))
        assertTrue(lines[6].contains("WARN:") && lines[6].endsWith("警告: 警告詳細"))
        assertTrue(lines[7].contains("ERROR:") && lines[7].endsWith("エラー: エラー詳細"))
        val expected = mapOf("ERROR" to 0, "WARN" to 0, "INFO" to 3, "DEBUG" to 4, "TRACE" to 6)
        verify(console, times(expected.getValue(level))).info(any(), anyOrNull())
        verify(console).warn(lines[6])
        verify(console).error(lines[7])
        verifyNoMoreInteractions(console)
    }

    /** 通常処理と AndroidTest を続けて実行しても、互いのログを上書きしない。 */
    @Test
    fun androidTestKeepsSeparateLog(@TempDir directory: Path) {
        val options = mapOf("androrm.moduleDir" to directory.toString())
        val main = directory.resolve("build/logs/AndrORM_KSP.log")
        val androidTest = directory.resolve("build/logs/androidTest/AndrORM_KSP.log")
        initialize(options).use { it.logDebug("通常の解析") }
        val before = Files.readAllLines(main)
        assertTrue(before.single().contains("通常の解析"))
        initialize(options + ("androrm.androidTest" to "true")).use { it.logTraceEntered("テストの解析") }
        assertEquals(before, Files.readAllLines(main))
        val testLines = Files.readAllLines(androidTest)
        assertTrue(testLines.single().contains("テストの解析"))
        initialize(options).use { it.logDebug("通常の再解析") }
        assertEquals(testLines, Files.readAllLines(androidTest))
        verifyNoInteractions(console)
    }

    /** 開発版でも出力先を解除した後は、前のファイルとコンソールに解析情報を流さない。 */
    @Test
    fun clearingDirectoryStopsDetailedLogging(@TempDir directory: Path) {
        initialize(mapOf("androrm.moduleDir" to directory.toString())).use {
            it.logDebug("最初の解析")
        }
        val file = directory.resolve("build/logs/AndrORM_KSP.log")
        val initial = Files.readAllLines(file)
        assertTrue(initial.single().contains("最初の解析"))
        initialize(mapOf("androrm.ksp.consoleLogLevel" to "TRACE")).use {
            it.logTraceEntered("次の入力")
            it.logInfo("次の処理")
            it.logDebug("次の解析")
            it.logTraceExiting("次の結果")
            it.logWarning("次の警告")
        }
        assertEquals(initial, Files.readAllLines(file))
        verify(console).warn("[AndrORM-KSP] WARN: 次の警告")
        verifyNoMoreInteractions(console)
    }

    /** 実際のアノテーション処理を通し、解析時の変換情報と終了値を確認する。 */
    @Test
    fun annotationHelperRecordsConversion(@TempDir directory: Path) {
        val annotation = AnnotationSpec.builder(ClassName("example", "Function"))
            .addMember("value = %S", "sample")
            .build()
        initialize(mapOf("androrm.moduleDir" to directory.toString())).use {
            AnnotationHelper().getSimpleName(annotation)
        }
        val lines = Files.readAllLines(directory.resolve("build/logs/AndrORM_KSP.log"))
        assertTrue(lines.any { it.contains("DEBUG: method: getFunctionAnnotation: Replace string") })
        assertTrue(lines.any { it.contains("TRACE: method: getSimpleName: Exiting:") && it.contains("sample") })
        verifyNoInteractions(console)
    }

    /** 開発版でも出力先がなければ内部情報を流さず、診断は維持する。 */
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = ["   ", "\t"])
    fun missingDirectoryKeepsDiagnostics(moduleDir: String?) {
        val options = mutableMapOf("androrm.ksp.consoleLogLevel" to "TRACE")
        if (moduleDir != null) options["androrm.moduleDir"] = moduleDir
        initialize(options).use {
            it.logTraceEntered("引数")
            it.logDebug("解析")
            it.logInfo("処理中")
            it.logTraceExiting("結果")
            it.logWarning("警告")
            it.logError("エラー")
        }
        verify(console).warn("[AndrORM-KSP] WARN: 警告")
        verify(console).error("[AndrORM-KSP] ERROR: エラー")
        verifyNoMoreInteractions(console)
    }
}
