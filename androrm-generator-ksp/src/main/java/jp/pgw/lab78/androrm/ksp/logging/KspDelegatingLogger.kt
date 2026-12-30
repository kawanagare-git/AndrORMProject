package jp.pgw.lab78.androrm.ksp.logging

import com.google.devtools.ksp.processing.KSPLogger
import jp.pgw.lab78.androrm.common.Constants.ARGUMENT_DELIMITER
import jp.pgw.lab78.androrm.common.logging.LogLevel
import jp.pgw.lab78.androrm.common.logging.interfaces.LoggerLike
import jp.pgw.lab78.androrm.ksp.logging.LogUtils.concat
import jp.pgw.lab78.androrm.ksp.logging.LogUtils.toSingleLineLogString

/**
 * ## KSP ロガー委譲クラス
 * 両版のエラー・警告と、開発用で有効なレベルの詳細ログを KSP に通知する。
 * @param logger KSP のロガーインスタンス
 * @param consoleLogLevel 開発用のコンソール表示レベル。警告とエラーは常に通知する。
 * @author Masahiro Inoue
 * @since 2026-02-27
 */
class KspDelegatingLogger(
    private val logger: KSPLogger,
    private val consoleLogLevel: LogLevel = LogLevel.WARN,
) : LoggerLike {
    /** 開発用コンソールの表示レベルを適用し、詳細ログを警告として扱わない。 */
    private inline fun detail(level: LogLevel, message: () -> String) {
        if (CreateLogger.isDevelopment && consoleLogLevel.isLoggable(level)) {
            logger.info(message())
        }
    }

    /** 整形済みの処理状況を出力する。 */
    override fun logInfo(infoMessage: String, vararg details: Any) =
        detail(LogLevel.INFO) { infoMessage }

    /** 整形済みの処理の開始を出力する。 */
    override fun logInfoEntered(infoMessage: String) =
        detail(LogLevel.INFO) { infoMessage }

    /** 整形済みの処理の終了を出力する。 */
    override fun logInfoExiting(infoMessage: String) =
        detail(LogLevel.INFO) { infoMessage }

    /** 整形済みのデバッグ情報を出力する。 */
    override fun logDebug(debugMessage: String, vararg details: Any) =
        detail(LogLevel.DEBUG) { debugMessage }

    /** 整形済みのメソッドの入口と引数を出力する。 */
    override fun logTraceEntered(vararg details: Any) =
        detail(LogLevel.TRACE) { concat(details.toList(), ARGUMENT_DELIMITER) }

    /** 整形済みのメソッドの出口と結果を出力する。 */
    override fun logTraceExiting(result: Any?) =
        detail(LogLevel.TRACE) { result?.toSingleLineLogString().orEmpty() }

    /** 検証時の警告を KSP に通知する。 */
    override fun logWarning(warnMessage: String, vararg details: Any) {
        logger.warn(warnMessage)
    }

    /** 定義や設定の不備を KSP のエラーとして通知する。 */
    override fun logError(errMessage: String, vararg details: Any) {
        logger.error(errMessage)
    }

    /** KSP が管理するロガーのため解放は不要。 */
    override fun close() = Unit
}
