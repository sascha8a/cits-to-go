package org.opentrafficmap.citstogo.logging

import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RotatingFileLogTest {
    @get:Rule val folder = TemporaryFolder()

    private fun lines(log: RotatingFileLog) = checkNotNull(log.read()).lines().dropLast(1)

    @Test
    fun historySurvivesANewProcessWithItsOwnHeader() {
        val first = RotatingFileLog(folder.root, { "session 1" })
        first.append("before restart")
        assertTrue(first.flush())

        val second = RotatingFileLog(folder.root, { "session 2" })
        second.append("after restart")
        assertEquals(listOf("session 1", "before restart", "session 2", "after restart"), lines(second))
    }

    @Test
    fun oldestFilesAreDiscardedAndOrderIsKept() {
        val log = RotatingFileLog(folder.root, { "h" }, maxFileBytes = 20, maxFiles = 3)
        repeat(20) { log.append("line %02d".format(it)) }
        val kept = lines(log)

        assertEquals((14..19).map { "line %02d".format(it) }, kept)
        assertEquals(3, folder.root.listFiles()!!.size)
        assertTrue(folder.root.listFiles()!!.all { it.length() <= 20 })
    }

    @Test
    fun clearRemovesStoredSessionsButKeepsTheHeader() {
        val log = RotatingFileLog(folder.root, { "h" }, maxFileBytes = 10, maxFiles = 3)
        repeat(10) { log.append("line $it") }
        assertTrue(log.clear())
        assertEquals(listOf("h"), lines(log))
    }

    @Test
    fun aStalledWriterDropsAndCountsInsteadOfBlocking() {
        val release = CountDownLatch(1)
        val opening = CountDownLatch(1)
        val log = RotatingFileLog(folder.root, { "h" }, queueCapacity = 2, openStream = { file: File ->
            opening.countDown()
            release.await()
            FileOutputStream(file, true)
        })
        assertTrue(opening.await(5, TimeUnit.SECONDS))
        repeat(5) { log.append("line $it") }
        release.countDown()
        // The queue is full until the writer resumes; read() waits for room.
        val kept = lines(log)
        log.append("later")

        assertEquals(listOf("h", "(3 log lines dropped)", "line 0", "line 1"), kept)
        assertEquals("later", lines(log).last())
    }

    @Test
    fun anUnwritableDirectoryDoesNotThrow() {
        val blocked = folder.newFile("not-a-directory")
        val log = RotatingFileLog(blocked, { "h" })
        log.append("line")
        log.flush()
        assertEquals("", log.read().orEmpty())
    }
}
