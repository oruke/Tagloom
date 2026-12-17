package com.oruke.tagloom.workspace

import com.oruke.tagloom.core.model.AttachmentBlockContent
import com.oruke.tagloom.core.model.Block
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.BlockTypes
import com.oruke.tagloom.core.model.Note
import com.oruke.tagloom.core.model.RichText
import com.oruke.tagloom.core.workspace.ManifestObjectKind
import com.oruke.tagloom.platform.WorkspaceAttachmentGateway
import com.oruke.tagloom.platform.decodeImageBitmapOrNull
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Surface as SkiaSurface
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 真实工作区端到端验证加密 Blob 附件（`image` / `file`）闭环：
 * 1. 导入 PNG 与纯文本字节后，磁盘仅落盘密文信封 `blobs/<id>.blob.enc` 且不含明文；
 * 2. 内存中直接解密并可由 Skia 解码为位图，绝不产生明文临时文件；
 * 3. 锁定工作区后立即清空内存缓存并拒绝读取，重新解锁后可从密文重新解密；
 * 4. 双设备真实服务器同步后，第二台设备可完整拉取并解密同一加密 Blob；
 * 5. 超过 20 MB 上限时被明确拒绝。
 */
class Adr024AttachmentEncryptionTest {
    /** 验证加密落盘、零明文磁盘残留、锁定清零与双设备服务器同步闭环。 */
    @Test
    fun encryptedBlobsPersistLockClearAndSyncAcrossTwoDevices() = ServerRecoveryTestEnvironment().use { env ->
        runBlocking {
            val first = env.device("attach-first")
            val recoveryKey = requireNotNull(first.gateway.prepareCreation("123456")).recoveryKeyText
            first.gateway.confirmCreation()
            first.gateway.serverRecovery.publish(env.address, env.bootstrap, recoveryKey)

            val second = env.device("attach-second")
            second.gateway.serverRecovery.restore(env.address, recoveryKey, "654321")

            val pngBytes = createSamplePngBytes()
            val secretText = "TAGLOOM_SECRET_ATTACHMENT_PAYLOAD_987654321".encodeToByteArray()

            // 设备 1 导入加密图片与文本附件。
            val importedImage = first.gateway.attachments.importBytes("diagram-shot.png", "image/png", pngBytes)
            val importedFile = first.gateway.attachments.importBytes("notes.txt", "text/plain", secretText)
            assertTrue(importedImage.isImage)
            assertFalse(importedFile.isImage)

            // 验证磁盘密文存在且不包含原始明文。
            val session1 = requireNotNull(first.manager.sessionOrNull())
            val blobRecord = session1.unlocked.payload.objects.single {
                it.kind == ManifestObjectKind.BLOB && it.objectId == importedFile.blobId.value
            }
            val encryptedFilePath = session1.paths.target(blobRecord.path)
            assertTrue(Files.isRegularFile(encryptedFilePath))
            val rawDiskText = Files.readAllBytes(encryptedFilePath).decodeToString()
            assertFalse(rawDiskText.contains("TAGLOOM_SECRET_ATTACHMENT_PAYLOAD"), "磁盘密文绝对不能泄露附件明文")

            // 保存引用两个加密附件的笔记并验证内存解码。
            first.gateway.saveNote(
                null,
                Note(
                    title = "含加密附件笔记",
                    directTagIds = emptyList(),
                    blocks = listOf(
                        Block(
                            id = BlockId("blk-img"),
                            type = BlockTypes.IMAGE,
                            orderKey = "0000000000",
                            content = AttachmentBlockContent(
                                blobId = importedImage.blobId,
                                fileName = importedImage.fileName,
                                mimeType = importedImage.mimeType,
                                caption = RichText(),
                            ),
                        ),
                        Block(
                            id = BlockId("blk-file"),
                            type = BlockTypes.FILE,
                            orderKey = "0000000001",
                            content = AttachmentBlockContent(
                                blobId = importedFile.blobId,
                                fileName = importedFile.fileName,
                                mimeType = importedFile.mimeType,
                                caption = RichText(),
                            ),
                        ),
                    ),
                ),
            )

            val readImg = requireNotNull(first.gateway.attachments.readBlobBytes(importedImage.blobId))
            assertContentEquals(pngBytes, readImg)
            assertNotNull(decodeImageBitmapOrNull(readImg), "解密后的 PNG 字节应能纯内存解码为 Compose ImageBitmap")

            // 校验超 20 MB 拦截。
            assertFailsWith<IllegalArgumentException> {
                first.gateway.attachments.importBytes(
                    "oversized.bin",
                    "application/octet-stream",
                    ByteArray(WorkspaceAttachmentGateway.MAX_ATTACHMENT_BYTES + 1) { 7 },
                )
            }

            // 同步到服务器并由设备 2 拉取解密核对。
            first.gateway.serverRecovery.updateIfChanged()
            second.gateway.serverRecovery.updateIfChanged()
            val syncedImageBytes = requireNotNull(second.gateway.attachments.readBlobBytes(importedImage.blobId))
            val syncedFileBytes = requireNotNull(second.gateway.attachments.readBlobBytes(importedFile.blobId))
            assertContentEquals(pngBytes, syncedImageBytes)
            assertContentEquals(secretText, syncedFileBytes)

            // 锁定后立即失效，重新解锁可再次从密文盘读取。
            first.gateway.lock()
            assertNull(first.gateway.attachments.readBlobBytes(importedFile.blobId))
            first.gateway.unlockRecentWorkspace("123456")
            val unlockedAgain = requireNotNull(first.gateway.attachments.readBlobBytes(importedFile.blobId))
            assertContentEquals(secretText, unlockedAgain)
            assertEquals("notes.txt", importedFile.fileName)
        }
    }

    /** 在内存中生成一张 32x32 真实有效 PNG 字节样本，不写磁盘。 */
    private fun createSamplePngBytes(): ByteArray {
        val surface = SkiaSurface.makeRasterN32Premul(32, 32)
        surface.canvas.clear(0xFF4F46E5.toInt())
        val image = surface.makeImageSnapshot()
        return requireNotNull(image.encodeToData(EncodedImageFormat.PNG)).bytes
    }
}
