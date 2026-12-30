package jp.pgw.lab78.androrm.ksp.logging

import com.google.devtools.ksp.processing.SymbolProcessorEnvironment
import jp.pgw.lab78.androrm.common.Constants.EMPTY_STRING
import jp.pgw.lab78.androrm.common.logging.LogLevel
import jp.pgw.lab78.androrm.common.logging.interfaces.LoggerLike
import java.net.JarURLConnection

/**
 * ## KSPロガー生成オブジェクト
 * ### KSP実行環境に応じたロガーを初期化し、共有インスタンスを提供する
 * @author Masahiro Inoue
 * @since 2026-04-17
 */
object CreateLogger {
    /**
     * このクラスを収めた開発専用 JAR のマニフェストだけを参照する。
     * 通常の配布 JAR やクラスディレクトリでは、利用側の指定で詳細ログを有効にしない。
     */
    internal val isDevelopment: Boolean = run {
        val type = CreateLogger::class.java
        val resource = type.getResource("CreateLogger.class")
        val jar = resource?.openConnection() as? JarURLConnection
        jar != null && jar.jarFileURL == type.protectionDomain.codeSource?.location &&
                jar.mainAttributes?.getValue("AndrORM-KSP-Development") == "true"
    }

    /** ログルートディレクトリ */
    private const val LOG_ROOT = "build"

    /** ログサブディレクトリ */
    private const val LOG_DIRECTORY = "logs"

    /** ロガーインスタンス */
    private lateinit var _logger: LoggerLike
    val logger: LoggerLike
        get() = _logger

    /**
     * ## ロガー初期化メソッド
     * ### KSP の SymbolProcessorEnvironment を使用して、ロガーインスタンスを初期化する
     * ### 設定値自体を開示せず、設定や定義の不備を KSP に通知する
     * @param environment KSP の SymbolProcessorEnvironment インスタンス
     * @author Masahiro Inoue
     * @since 2026-04-17
     */
    fun initialize(environment: SymbolProcessorEnvironment) {
        val options = environment.options
        val requestedLevel = options["androrm.ksp.consoleLogLevel"]
        val consoleLogLevel = LogLevel.entries.firstOrNull { it.name.equals(requestedLevel, ignoreCase = true) }
        // 開発用の AndroidTest だけを固定のサブディレクトリに分ける。
        val androidTest = isDevelopment && options["androrm.androidTest"] == "true"
        _logger = CompositeLogger(
            environment.logger,
            consoleLogLevel ?: LogLevel.WARN,
            options["androrm.moduleDir"] ?: EMPTY_STRING,
            LOG_ROOT,
            if (androidTest) "$LOG_DIRECTORY/androidTest" else LOG_DIRECTORY
        )
        if (requestedLevel != null && consoleLogLevel == null) {
            _logger.logError("Invalid androrm.ksp.consoleLogLevel. Use ERROR, WARN, INFO, DEBUG or TRACE.")
        }
    }
}
