package org.fossistant.assistant

import org.fossistant.assistant.model.ChatMessage
import org.fossistant.assistant.ui.ChatHistoryStore
import org.fossistant.assistant.ui.PreviousChatSession
import org.fossistant.assistant.util.DeviceLock
import org.fossistant.assistant.util.SecretCipher
import org.fossistant.assistant.util.SharedHttp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SecurityAndEfficiencyAuditTest {

    @Test
    fun deviceLockBlocksAllOfflineNoteTools() {
        assertTrue(DeviceLock.SENSITIVE_TOOLS.contains("create_note"))
        assertTrue(DeviceLock.SENSITIVE_TOOLS.contains("read_notes"))
        assertTrue(DeviceLock.SENSITIVE_TOOLS.contains("append_note"))
    }

    @Test
    fun sharedHttpRejectsLocalAndLanHostnamesAsPublic() {
        assertFalse(SharedHttp.isPublicHostnameLabel("localhost"))
        assertFalse(SharedHttp.isPublicHostnameLabel("nas.local"))
        assertFalse(SharedHttp.isPublicHostnameLabel("router.lan"))
        assertFalse(SharedHttp.isPublicHostnameLabel("printer.home"))
        assertFalse(SharedHttp.isPublicHostnameLabel("box.home.arpa"))
        assertFalse(SharedHttp.isPublicHostnameLabel("db.internal"))
        assertTrue(SharedHttp.isPublicHostnameLabel("example.com"))
    }

    @Test
    fun secretCipherEncryptOrNullPreservesBlankAndEncryptedInputs() {
        assertEquals("", SecretCipher.encryptOrNull(""))
        assertEquals("enc:v1:abc:def", SecretCipher.encryptOrNull("enc:v1:abc:def"))
        // In JVM unit tests without AndroidKeyStore provider, passthrough keeps tests functional
        assertEquals("test-token", SecretCipher.encryptOrNull("test-token"))
    }

    @Test
    fun fileProviderPathsNeverExposeRootDirectories() {
        val filePathsXml = File("src/main/res/xml/file_paths.xml")
            .takeIf { it.exists() }
            ?: File("app/src/main/res/xml/file_paths.xml")
        assertTrue("file_paths.xml should exist", filePathsXml.exists())
        val xml = filePathsXml.readText()
        assertFalse("FileProvider must not expose root '.' directory", xml.contains("path=\".\""))
        assertTrue(xml.contains("path=\"camera/\""))
        assertTrue(xml.contains("path=\"exports/\""))
        assertTrue(xml.contains("path=\"screenshots/\""))
        assertTrue(xml.contains("path=\"generated_images/\""))
        assertTrue(xml.contains("path=\"recordings/\""))
        assertTrue(xml.contains("path=\"attachments/\""))
    }

    @Test
    fun chatHistoryStoreCoalescesBurstWritesToLatestSnapshot() {
        val tempDir = Files.createTempDirectory("fossistant_chat_burst").toFile()
        try {
            val store = ChatHistoryStore(tempDir)
            for (i in 1..25) {
                store.upsert(
                    PreviousChatSession(
                        id = "burst-chat",
                        title = "Turn $i",
                        messages = listOf(
                            ChatMessage(id = "m$i", text = "Hello $i", isUser = true)
                        )
                    )
                )
            }
            // Wait briefly for the single-thread writer to flush the coalesced snapshot
            val deadline = System.currentTimeMillis() + 3_000L
            var reloadedTitle = ""
            while (System.currentTimeMillis() < deadline) {
                val reloaded = ChatHistoryStore(tempDir).sessions.value
                reloadedTitle = reloaded.firstOrNull { it.id == "burst-chat" }?.title.orEmpty()
                if (reloadedTitle == "Turn 25") break
                Thread.sleep(30)
            }
            assertEquals("Turn 25", reloadedTitle)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
