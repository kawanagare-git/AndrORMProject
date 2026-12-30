package jp.pgw.lab78.androrm.database

import androidx.test.ext.junit.runners.AndroidJUnit4
import jp.pgw.lab78.androrm.database.AndrOrmDatabaseAndroidTest.Step27BlobTable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.logging.Handler
import java.util.logging.LogRecord
import java.util.logging.Logger

/** Debug APK に組み込まれた実際のメソッドを通して AOP ログを検証する。 */
@RunWith(AndroidJUnit4::class)
class AspectJLoggingAndroidTest {
    /** DB を更新せずに INFO・TRACE の開始と終了、二重出力、ログ停止を確認する。 */
    @Test
    fun wovenMethods_logOnceAndRespectDisabledLogging() {
        val key = "androrm.logging.enabled"
        val previous = System.getProperty(key)
        val capture = LogCapture()
        val loggers = listOf(Logger.getLogger("app-AOP"), Logger.getLogger("app"))
        try {
            System.setProperty(key, "true")
            // LogScope.APP の初期化時に既存のハンドラーが整理されるため、初期化後に記録を始める。
            Select(Step27BlobTable::class).limit(1)
            loggers.forEach { it.addHandler(capture) }

            Select(Step27BlobTable::class).limit(1)
            val insert = Insert(Step27BlobTable::class).addEntity(Step27BlobTable(1, byteArrayOf(1)))
            val sql = insert.build()
            capture.assertSingleCall("Select", "limit")
            capture.assertSingleCall("Insert", "build")
            assertTrue(capture.messages.any { it == "EXITING return=$sql" })

            System.setProperty(key, "false")
            capture.messages.clear()
            assertEquals(sql, insert.build())
            assertTrue("ログ停止中に出力がありました", capture.messages.isEmpty())
        } finally {
            loggers.forEach { it.removeHandler(capture) }
            if (previous == null) System.clearProperty(key) else System.setProperty(key, previous)
        }
    }

    /** テスト実行中のスレッドから出たログだけをメモリに保持する。 */
    private class LogCapture : Handler() {
        private val owner = Thread.currentThread()
        val messages = mutableListOf<String>()

        /** ログの本文を記録する。 */
        override fun publish(record: LogRecord) {
            if (Thread.currentThread() === owner) messages.add(record.message)
        }

        /** 開始・終了の順序と件数を照合する。 */
        fun assertSingleCall(type: String, method: String) {
            val suffix = ": class=jp.pgw.lab78.androrm.database.$type, method=$method"
            assertEquals(
                listOf("ENTERED$suffix", "EXITING$suffix"),
                messages.filter { it.endsWith(suffix) },
            )
        }

        /** ファイル出力は行わない。 */
        override fun flush() = Unit

        /** 解放対象のファイルはない。 */
        override fun close() = Unit
    }
}
