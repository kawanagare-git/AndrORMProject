package jp.pgw.lab78.androrm.ksp.logging

import com.google.devtools.ksp.processing.KSPLogger
import jp.pgw.lab78.androrm.common.Constants.ARGUMENT_DELIMITER
import jp.pgw.lab78.androrm.common.Constants.LogPhase.*
import jp.pgw.lab78.androrm.common.Constants.ModuleLabel.KSP
import jp.pgw.lab78.androrm.common.logging.LogLevel
import jp.pgw.lab78.androrm.common.logging.interfaces.LoggerLike
import jp.pgw.lab78.androrm.ksp.logging.DefaultLogMessageGenerator.generateDebugMessage
import jp.pgw.lab78.androrm.ksp.logging.DefaultLogMessageGenerator.generateErrorMessage
import jp.pgw.lab78.androrm.ksp.logging.DefaultLogMessageGenerator.generateInfoMessage
import jp.pgw.lab78.androrm.ksp.logging.DefaultLogMessageGenerator.generateTraceMessage
import jp.pgw.lab78.androrm.ksp.logging.DefaultLogMessageGenerator.generateWarningMessage
import jp.pgw.lab78.androrm.ksp.logging.LogUtils.concat
import jp.pgw.lab78.androrm.ksp.logging.LogUtils.getMethodName
import jp.pgw.lab78.androrm.ksp.logging.LogUtils.toSingleLineLogString
import java.io.File
import java.io.IOException
import java.nio.file.InvalidPathException
import java.nio.file.Path

/**
 * ## 複合ロガー
 * 開発用の詳細ログをファイルに残す。配布版では警告・エラーの本文だけを通知する。
 * @param logger KSP のロガーインスタンス
 * @param consoleLogLevel 開発時のコンソール表示レベル。ファイルの記録対象には影響しない。
 * @param fullFilePath 診断の出力先。未指定時はファイルを作成しない。
 * @author Masahiro Inoue
 * @since 2026-03-10
 */
class CompositeLogger(
    logger: KSPLogger,
    consoleLogLevel: LogLevel = LogLevel.WARN,
    fullFilePath: Path?
) : LoggerLike {
    /** モジュールの指定がある場合にだけ診断ファイルのパスを組み立てる。 */
    constructor(
        logger: KSPLogger,
        consoleLogLevel: LogLevel,
        moduleDir: String,
        vararg subDirectories: String
    ) : this(
        logger, consoleLogLevel,
        diagnosticPath(logger, moduleDir, subDirectories)
    )

    private val console = KspDelegatingLogger(logger, consoleLogLevel)
    private val file = fullFilePath?.let { FileDelegatingLogger(it) }
    private var fileFailed = false

    /** 出力先がない場合や配布版では内部情報を文字列化しない。 */
    private val detailed = CreateLogger.isDevelopment && file != null

    /** コンソール側の表示レベルにかかわらず、ファイルにも同じメッセージを渡す。 */
    private inline fun dispatch(action: (LoggerLike) -> Unit) {
        action(console)
        if (!fileFailed) accessFile { action(it) }
    }

    /** 解析時だけ補足引数を一行にまとめる。 */
    private fun withDetails(message: String, details: Array<out Any>): String =
        if (details.isEmpty()) message
        else "$message: ${concat(details.toList(), ARGUMENT_DELIMITER).toSingleLineLogString()}"

    /** 開発時の処理状況を記録する。 */
    override fun logInfo(infoMessage: String, vararg details: Any) {
        if (!detailed) return
        val message = withDetails(generateInfoMessage(infoMessage, getMethodName()), details)
        dispatch { it.logInfo(message) }
    }

    /** 処理の開始を記録する。 */
    override fun logInfoEntered(infoMessage: String) {
        if (!detailed) return
        val message = "${generateInfoMessage(infoMessage, getMethodName())}: ${ENTERED.tag}"
        dispatch { it.logInfoEntered(message) }
    }

    /** 処理の終了を記録する。 */
    override fun logInfoExiting(infoMessage: String) {
        if (!detailed) return
        val message = "${generateInfoMessage(infoMessage, getMethodName())}: ${EXITING.tag}"
        dispatch { it.logInfoExiting(message) }
    }

    /** 警告は両版で通知し、開発用に限り呼び出し元と補足情報を含める。 */
    override fun logWarning(warnMessage: String, vararg details: Any) {
        val message = if (detailed) {
            withDetails(generateWarningMessage(warnMessage, getMethodName()), details)
        } else {
            "${KSP.tag} WARN: ${warnMessage.toSingleLineLogString()}"
        }
        dispatch { it.logWarning(message) }
    }

    /** エラーは両版で通知し、開発用に限り呼び出し元と補足情報を含める。 */
    override fun logError(errMessage: String, vararg details: Any) {
        val message = if (detailed) {
            withDetails(generateErrorMessage(errMessage, getMethodName()), details)
        } else {
            "${KSP.tag} ERROR: ${errMessage.toSingleLineLogString()}"
        }
        dispatch { it.logError(message) }
    }

    /** デバッグ用の値を開発時だけ記録する。 */
    override fun logDebug(debugMessage: String, vararg details: Any) {
        if (!detailed) return
        val message = withDetails(generateDebugMessage(debugMessage, getMethodName()), details)
        dispatch { it.logDebug(message) }
    }

    /** メソッドの入口と引数を開発時だけ記録する。 */
    override fun logTraceEntered(vararg details: Any) {
        if (!detailed) return
        val message = withDetails("${generateTraceMessage(getMethodName())}: ${ENTERED.tag}", details)
        dispatch { it.logTraceEntered(message) }
    }

    /** メソッドの出口と結果を開発時だけ記録する。 */
    override fun logTraceExiting(result: Any?) {
        if (!detailed) return
        val message = "${generateTraceMessage(getMethodName())}: ${EXITING.tag}" +
                (result?.let { ": ${it.toSingleLineLogString()}" } ?: "")
        dispatch { it.logTraceExiting(message) }
    }

    /** ファイル障害はパスを含む例外文を転記せず、KSP のエラーとして一度だけ通知する。 */
    private inline fun accessFile(action: (FileDelegatingLogger) -> Unit) {
        val target = file ?: return
        try {
            action(target)
        } catch (_: IOException) {
            if (!fileFailed) {
                fileFailed = true
                console.logError("${KSP.tag} ERROR: Cannot write the KSP log. Check androrm.moduleDir and write permissions.")
            }
        }
    }

    /** 書き込みに失敗した場合も開いたファイルを解放する。 */
    override fun close() {
        accessFile { it.close() }
        console.close()
    }
}

/** 未指定時はパスを組み立てない。不正なパスは設定名だけを通知する。 */
private fun diagnosticPath(logger: KSPLogger, moduleDir: String, subDirectories: Array<out String>): Path? {
    if (moduleDir.isBlank()) return null
    return try {
        Path.of(moduleDir, subDirectories.joinToString(File.separator), KSP.logFilename)
    } catch (_: InvalidPathException) {
        logger.error("${KSP.tag} ERROR: Invalid androrm.moduleDir. Specify a valid module directory.")
        null
    }
}
