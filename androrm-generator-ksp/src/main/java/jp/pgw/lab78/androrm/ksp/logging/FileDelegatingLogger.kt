package jp.pgw.lab78.androrm.ksp.logging

import jp.pgw.lab78.androrm.common.Constants.ARGUMENT_DELIMITER
import jp.pgw.lab78.androrm.common.logging.interfaces.LoggerLike
import jp.pgw.lab78.androrm.ksp.logging.LogUtils.concat
import jp.pgw.lab78.androrm.ksp.logging.LogUtils.toSingleLineLogString
import java.io.BufferedWriter
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

/**
 * ## ファイル委譲ロガークラス
 * ### 最初の書き込みでファイルを開き、開発用は全レベル、配布版は警告とエラーを記録する
 * @param logFilePath ログの出力先パス
 * @author Masahiro Inoue
 * @since 2026-03-10
 */
class FileDelegatingLogger(
    private val logFilePath: Path
) : LoggerLike {
    /** 排他制御用 */
    private val lock = Any()

    /** ログファイルへの書き込み用バッファードライター */
    private val writerDelegate = lazy {
        logFilePath.parent?.let { Files.createDirectories(it) }
        Files.newBufferedWriter(
            logFilePath,
            StandardCharsets.UTF_8,
            StandardOpenOption.CREATE,
            StandardOpenOption.TRUNCATE_EXISTING,
            StandardOpenOption.WRITE
        )
    }
    private val writer: BufferedWriter by writerDelegate

    /**
     * ## ログファイル追記メソッド
     * @param message 出力メッセージ
     * @author Masahiro Inoue
     * @since 2026-03-10
     */
    private fun append(message: String) {
        synchronized(lock) {
            writer.appendLine(message)
            writer.flush()
        }
    }

    /** 開発用ファイルにはコンソールの表示レベルによらず全レベルを記録する。 */
    private inline fun detail(message: () -> String) {
        if (CreateLogger.isDevelopment) append(message())
    }

    /** 整形済みの処理状況を出力する。 */
    override fun logInfo(infoMessage: String, vararg details: Any) =
        detail { infoMessage }

    /** 整形済みの処理の開始を出力する。 */
    override fun logInfoEntered(infoMessage: String) =
        detail { infoMessage }

    /** 整形済みの処理の終了を出力する。 */
    override fun logInfoExiting(infoMessage: String) =
        detail { infoMessage }

    /** 整形済みのデバッグ情報を出力する。 */
    override fun logDebug(debugMessage: String, vararg details: Any) =
        detail { debugMessage }

    /** 整形済みのメソッドの入口と引数を出力する。 */
    override fun logTraceEntered(vararg details: Any) =
        detail { concat(details.toList(), ARGUMENT_DELIMITER) }

    /** 整形済みのメソッドの出口と結果を出力する。 */
    override fun logTraceExiting(result: Any?) =
        detail { result?.toSingleLineLogString().orEmpty() }

    /** 警告の本文を記録する。 */
    override fun logWarning(warnMessage: String, vararg details: Any) {
        append(warnMessage)
    }

    /** エラーの本文を記録する。 */
    override fun logError(errMessage: String, vararg details: Any) {
        append(errMessage)
    }

    /**
     * ## クローズメソッド
     * ### ロガーのクローズ処理を行うメソッド
     * @author Masahiro Inoue
     * @since 2026-03-13
     */
    override fun close() {
        synchronized(lock) {
            if (writerDelegate.isInitialized()) {
                writer.close()
            }
        }
    }
}
