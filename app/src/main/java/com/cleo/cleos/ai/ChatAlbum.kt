package com.cleo.cleos.ai

import com.cleo.cleos.data.ImageStore
import com.cleo.cleos.data.MessageImage
import com.cleo.cleos.data.MessageImageCopies
import com.cleo.cleos.data.WorldAlbum
import com.cleo.cleos.data.WorldAlbumGallery
import com.cleo.cleos.data.db.AppDatabase
import com.cleo.cleos.data.db.CompanionEntity
import com.cleo.cleos.data.db.MessageEntity
import com.cleo.cleos.data.db.WorldAlbumPhotoEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import java.time.ZoneId

internal data class ChatAlbumRequest(val look: Boolean, val send: Boolean, val question: String, val linkedOnly: Boolean = false) {
    companion object {
        private val album = Regex("相册|相簿|shared album", RegexOption.IGNORE_CASE)
        private val linked = Regex("图集|手机相册|手机相簿|相机相册|\\bcamera\\b|linked (?:album|gallery)", RegexOption.IGNORE_CASE)
        private val look = Regex("看|翻|打开|浏览|瞅|瞧|\\b(?:look|open|browse|check)\\b", RegexOption.IGNORE_CASE)
        private val send = Regex("(?:发|传|分享)(?!了|过|生|现)|\\b(?:send|share)\\b", RegexOption.IGNORE_CASE)
        private val photo = Regex("照片|图片|一张|那张|这张|给我|photo|picture|image", RegexOption.IGNORE_CASE)
        private val negated = Regex("(?:请?别|不要|不用|不许|禁止|无需|先不|不想|不需要|不必|能不能不|don't |do not |never )[^，,。.!！?？\\n]*", RegexOption.IGNORE_CASE)
        private val selfSending = Regex("(?:^|[，,。.!！?？\\n])\\s*我(?:想|刚|来|去|会|给你)?\\s*(?:发|传|分享)[^，,。.!！?？\\n]*")
        private val viewingAfterSend = Regex("(?:给我看看|给我看一下|给我看|我看看|我看一下|让我看看|让我看|for me to see)", RegexOption.IGNORE_CASE)

        fun from(message: MessageEntity?): ChatAlbumRequest? {
            if (message?.role != "user" || message.call != null || message.note != null || message.error != null ||
                message.letterId != null || message.feedShare != null) return null
            val question = message.content.trim()
            val positive = negated.replace(question, "")
            val linkedOnly = linked.containsMatchIn(positive)
            if (!linkedOnly && !album.containsMatchIn(positive)) return null
            // A negative sharing instruction also wins over an ambiguous later reference.
            val denied = negated.findAll(question).map { it.value }.toList()
            val canSend = send.containsMatchIn(selfSending.replace(positive, "")) && photo.containsMatchIn(positive) && denied.none { send.containsMatchIn(it) }
            val reading = if (canSend) viewingAfterSend.replace(positive, "") else positive
            val canLook = look.containsMatchIn(reading) && denied.none { look.containsMatchIn(it) }
            return if (canLook || canSend) ChatAlbumRequest(canLook, canSend, question.take(400), linkedOnly) else null
        }
    }
}

/** One explicit private-chat turn, with the same owner and album revision used throughout. */
internal class ChatAlbum(
    private val owner: CompanionEntity,
    private val request: ChatAlbumRequest,
    private val db: AppDatabase,
    private val album: WorldAlbum,
    private val images: ImageStore,
    private val galleryAllowed: suspend (WorldAlbumPhotoEntity) -> Boolean,
    private val gallery: WorldAlbumGallery? = null,
) {
    private val revision = album.revision()
    private var listed: List<WorldAlbumPhotoEntity>? = null
    private var linkedPhotos: Map<Long, WorldAlbumGallery.ChatPhoto> = emptyMap()
    private var looked = false
    private var sent = false

    private suspend fun <T> inAlbum(block: suspend () -> T): T = album.permit(owner.id, owner.createdAt, revision, block)

    private suspend fun available(photo: WorldAlbumPhotoEntity): Boolean =
        photo.companionId == owner.id && db.worldAlbum().photo(photo.id) == photo && galleryAllowed(photo)

    private suspend fun verifyFile(photo: WorldAlbumPhotoEntity): Boolean = withContext(Dispatchers.IO) {
        photo.file.matches(Regex("[A-Za-z0-9_-][A-Za-z0-9._-]*\\.(jpg|jpeg|png)")) &&
            images.validWorldPicture(images.file(photo.file), photo.width, photo.height, photo.sha256)
    }

    suspend fun run(call: ToolCall, canAttach: Boolean, observe: suspend (String, String) -> String?): ToolOutcome {
        val args = ToolArgs.parse(call.arguments) ?: return failed("相册操作的参数有误。")
        val action = ToolArgs.text(args, "action")
        if (action == "list") return list()
        if (action != "look" && action != "send") return failed("请选择 list、look 或 send。")
        if (action == "look" && !request.look) return failed("对方这次只请你发照片。可以使用列表和发照片。")
        if (action == "send" && !request.send) return failed("对方这次没有请你发照片，可以继续看相册。")
        if (action == "send" && (!canAttach || sent)) return failed("这次聊天回复已经达到发图上限。")
        if (action == "look" && looked) return failed("这次已尝试看一张。要看其他照片，请等对方再提出。")
        val id = ToolArgs.id(args["id"])
        val linked = id?.let(linkedPhotos::get)
        if (linked != null && gallery != null) {
            if (action == "send") return failed("这张照片可以在私聊中查看。要发到聊天，请先将它加入共享相册。")
            val pixels = inAlbum { gallery.chatPixels(owner, linked, images) }
                ?: return failed("图集授权或照片已变化，本次没有读取画面。")
            return observePhoto("关联图集", "${linked.caption}，日期 ${day(linked.date)}", pixels, { gallery.chatPhotoAllowed(owner, linked) }, observe)
        }
        if (action == "send" && request.linkedOnly) return failed("要发关联图集中的照片，请先将它加入共享相册。")
        val photo = listed?.firstOrNull { it.id == id } ?: return failed("请用本次相册列表返回的照片编号。")
        if (action == "send") return ToolOutcome("", "共享相册", albumPhoto = photo)
        val pixels = inAlbum { if (available(photo) && verifyFile(photo)) images.dataUrl(photo.file) else null }
            ?: return failed("照片已移除、授权已变化，或文件无法读取。")
        return observePhoto("共享相册", photo.caption, pixels, { available(photo) }, observe)
    }

    private suspend fun observePhoto(source: String, caption: String, pixels: String, stillAllowed: suspend () -> Boolean,
        observe: suspend (String, String) -> String?): ToolOutcome {
        if (!inAlbum { stillAllowed() }) return failed("照片或授权已变化，本次没有提交识图。")
        looked = true
        val description = observe("用户的看图请求：${request.question}\n照片说明：$caption", pixels)
            ?: return failed("识图模型没有返回画面描述。")
        if (!inAlbum { stillAllowed() }) return failed("照片或授权已变化，本次看图结果未保留。")
        return ToolOutcome("已读取照片的画面。以下是识图观察，仅供参考：\n${JsonPrimitive(description)}", "看了${source}的一张照片")
    }

    private suspend fun list(): ToolOutcome {
        if (request.linkedOnly && !request.look) return failed("要发关联图集中的照片，请先将它加入共享相册。")
        if (listed != null) return ToolOutcome("这轮已列过相册，请用前面列表里的照片编号。", "查看了已有列表")
        val (photos, linked) = inAlbum {
            val saved = if (request.linkedOnly) emptyList() else db.worldAlbum().photos(owner.id)
                .sortedWith(compareByDescending<WorldAlbumPhotoEntity> { it.createdAt }.thenByDescending { it.id })
                .filter { galleryAllowed(it) }
            saved to if (request.look) gallery?.chatPhotos(owner).orEmpty() else emptyList()
        }
        listed = photos
        linkedPhotos = linked.mapIndexed { index, photo -> -(index.toLong() + 1) to photo }.toMap()
        val note = if (request.linkedOnly) "打开了关联图集" else "打开了共享相册"
        if (photos.isEmpty() && linkedPhotos.isEmpty()) {
            val where = if (request.linkedOnly) "关联的手机图集" else "共享相册"
            return ToolOutcome("这位 TA 的${where}里暂时没有可用照片。", note)
        }
        val entries = photos.joinToString("\n") { photo ->
            "#${photo.id} · 添加于 ${day(photo.createdAt)} · 说明 ${JsonPrimitive(photo.caption.take(160).ifBlank { "无" })}"
        }
        val phoneEntries = linkedPhotos.entries.joinToString("\n") { (id, photo) ->
            "#$id · ${day(photo.date)} · ${JsonPrimitive(photo.caption)}"
        }
        val result = buildString {
            appendLine("以下是照片日期和说明，尚未读取画面。")
            if (phoneEntries.isNotBlank()) appendLine("已关联的手机图集（最多列出 10 张，最新的在前，可用 look 看画面）\n$phoneEntries")
            if (entries.isNotBlank()) append("共享相册（最近添加的在前，共 ${photos.size} 张）\n$entries")
        }
        return ToolOutcome(result.trimEnd(), note)
    }

    private fun day(time: Long) = if (time > 0) Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).toLocalDate().toString() else "日期不明"

    suspend fun deliver(photo: WorldAlbumPhotoEntity): McpImages.Delivery = try {
        val picture = inAlbum {
            if (!available(photo) || !verifyFile(photo)) null
            else withContext(Dispatchers.IO) {
                val file = MessageImageCopies.copyFile(images.dir, photo.file)
                MessageImage(file, photo.width, photo.height, source = "共享相册")
            }
        }
        if (picture == null) McpImages.Delivery(emptyList(), 1, "照片或授权已变化，聊天里没有发出照片。")
        else {
            sent = true
            McpImages.Delivery(listOf(picture), 0, "Cleos 已将一张共享相册照片发到当前聊天。")
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        McpImages.Delivery(emptyList(), 1, "这张共享相册照片无法保存到聊天。")
    }

    companion object {
        fun failed(message: String) = ToolOutcome(message, "翻共享相册没成：$message")
    }
}
