package dev.nanovoice

import dev.nanovoice.agent.AgentDocument
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReceivedFilesTest {
    private val root = createTempDirectory("received").toFile()
    private val dir = File(root, "chat/received")
    private var clock = 1_000_000_000L

    @AfterTest fun clean() {
        root.deleteRecursively()
    }

    private fun files() = ReceivedFiles(dir) { clock }

    @Test fun aDocumentIsKeptUnderItsNameAndTwoWithTheSameNameStayApart() {
        val first = files().keep("Spese 2026.pdf", AgentDocument("application/pdf", "uno".toByteArray()))!!
        val second = files().keep("Spese 2026.pdf", AgentDocument("application/pdf", "due".toByteArray()))!!
        assertEquals("Spese 2026.pdf", first.name)
        assertEquals(3, first.size)
        assertNotEquals(first.path, second.path)
        assertContentEquals("uno".toByteArray(), files().fileOf(first)!!.readBytes())
        assertContentEquals("due".toByteArray(), files().fileOf(second)!!.readBytes())
    }

    @Test fun anAppToInstallIsNeverKeptAndNamesCannotLeaveTheFolder() {
        assertNull(files().keep("aggiornamento.apk", AgentDocument("application/octet-stream", byteArrayOf(1))))
        assertNull(files().keep("x.bin", AgentDocument("application/vnd.android.package-archive", byteArrayOf(1))))
        val sneaky = files().keep("../../shared_prefs/x.xml", AgentDocument("text/xml", byteArrayOf(1)))!!
        assertEquals("x.xml", sneaky.name)
        assertTrue(files().fileOf(sneaky)!!.canonicalPath.startsWith(dir.canonicalPath))
        assertEquals("file", ReceivedFiles.safeName("..."))
        // A path in a stored chat that points elsewhere is not opened.
        assertNull(files().fileOf(ReceivedFile("../conversation.json", "c", 1, "text/plain")))
    }

    @Test fun filesNoMessageShowsGoButOnlyAfterAWhile() {
        val kept = files().keep("a.csv", AgentDocument("text/csv", byteArrayOf(1)))!!
        val dropped = files().keep("b.csv", AgentDocument("text/csv", byteArrayOf(2)))!!
        File(dir, dropped.path).parentFile.setLastModified(clock)
        File(dir, kept.path).parentFile.setLastModified(clock)
        clock += 60_000 // a minute later its message may still be on its way to the saved chat
        files().keepOnly(setOf(kept.path))
        assertNotNull(files().fileOf(dropped))
        clock += 20 * 60_000
        files().keepOnly(setOf(kept.path))
        assertNull(files().fileOf(dropped))
        assertNotNull(files().fileOf(kept))
        files().keepOnly(emptySet()) // "Cancella i messaggi"
        assertNull(files().fileOf(kept))
    }

    @Test fun sizesReadAsPeopleSayThem() {
        assertEquals("12 byte", humanSize(12))
        assertEquals("340 kB", humanSize(340 * 1024L))
        assertEquals("1,5 MB", humanSize(1536 * 1024L))
    }
}
