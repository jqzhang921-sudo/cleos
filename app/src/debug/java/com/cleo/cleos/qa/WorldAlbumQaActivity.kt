package com.cleo.cleos.qa

import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.room.Room
import com.cleo.cleos.CleosApp
import com.cleo.cleos.ai.*
import com.cleo.cleos.data.*
import com.cleo.cleos.data.db.*
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicInteger

/** Emulator-only isolated Room + synthetic pixels/API interceptor. Never reads the user's album. */
class WorldAlbumQaActivity : ComponentActivity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val checks = mutableListOf<String>()
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        check(Build.HARDWARE in setOf("ranchu", "goldfish") && applicationInfo.flags and 2 != 0)
        scope.launch {
            val result = JSONObject()
            try { exercise(); exerciseChat(); result.put("ok", true) }
            catch (e: Throwable) { result.put("ok", false).put("error", e.stackTraceToString()) }
            File(filesDir, "world-album-qa-result.json").writeText(result.put("checks", JSONArray(checks)).put("externalModelRequests", 0).toString(2))
            withContext(Dispatchers.Main) { finish() }
        }
    }
    private suspend fun exercise() {
        val db = Room.inMemoryDatabaseBuilder(applicationContext, AppDatabase::class.java).build()
        val secrets = SecretStore(applicationContext)
        val base = "https://album-qa301.invalid/v1"
        val owner = CompanionEntity(id = 990301, name = "Synthetic album", createdAt = 1, apiBaseUrl = base, apiModel = "synthetic")
        val other = owner.copy(id = 990302)
        val photo = WorldAlbumPhotoEntity(1, owner.id, "album-00000000-0000-0000-0000-000000000001.jpg", 1, 1, "a".repeat(64), "CAPTION_A", 1)
        val requests = mutableListOf<String>()
        var choice: Long? = 1L
        var note = "OLD_VIEW_A"
        var action = "seen"
        var reject = false
        var slow = false
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            check(chain.request().url.host == "album-qa301.invalid")
            val raw = Buffer().also { chain.request().body!!.writeTo(it) }.readUtf8()
            synchronized(requests) { requests.add(raw) }
            val tool = JSONObject(raw).getJSONArray("tools").getJSONObject(0).getJSONObject("function").getString("name")
            val choosing = tool == "world_choose_album"
            if (!choosing && slow) Thread.sleep(1200)
            if (!choosing && reject) Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(400).message("rejected")
                .body("""{"error":{"message":"image input is not supported"}}""".toResponseBody("application/json".toMediaType())).build()
            else {
                val args = if (choosing) JSONObject().put("photo_id", choice ?: JSONObject.NULL)
                    else JSONObject().put("action", action).put("note", if (action == "pause") "" else note).put("question", "")
                val call = JSONObject().put("index", 0).put("id", "qa-${requests.size}").put("type", "function")
                    .put("function", JSONObject().put("name", tool).put("arguments", args.toString()))
                val event = JSONObject().put("choices", JSONArray().put(JSONObject().put("delta", JSONObject().put("tool_calls", JSONArray().put(call))).put("finish_reason", "tool_calls")))
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body("data: $event\n\ndata: [DONE]\n\n".toResponseBody("text/event-stream".toMediaType())).build()
            }
        }.build()
        val library = WorldLibrary(db, secrets, WorldReader(ChatClient(http, diagnostic = {})), scope, occupied = { false },
            albumPixels = { "data:image/jpeg;base64,/9j/2Q==" })
        val scheduler = WorldAlbumScheduler(applicationContext, db, secrets, library, scope)
        suspend fun attempts() = db.world().state(owner.id)?.attempts ?: 0
        suspend fun manual() {
            library.startAlbum(owner.id, owner.createdAt, photo)
            withTimeout(15000) { while (owner.id in library.busy.value) delay(10) }
        }
        try {
            check(secrets.key(base) == null); secrets.setKey(base, "SYNTHETIC_ONLY")
            db.companions().insert(owner); db.companions().insert(other); db.worldAlbum().add(photo)
            library.browseAlbumInBackground(owner.id, owner.createdAt) { true }
            check(requests.size == 2 && db.worldAlbum().looks(owner.id).single().content == note && attempts() == 1)
            checks += "unseen photo is chosen, actually viewed and confirmed once"
            val state = db.world().state(owner.id)
            repeat(3) { library.browseAlbumInBackground(owner.id, owner.createdAt) { true } }
            check(requests.size == 2 && db.world().state(owner.id) == state && db.worldAlbum().looks(owner.id).size == 1)
            checks += "repeated automatic opportunities with no unseen photos use no network or quota"
            db.worldAlbum().add(photo.copy(id = 2, companionId = other.id, file = "other.jpg"))
            db.worldAlbum().add(WorldAlbumLookEntity(companionId = other.id, photoId = 2, photoSha256 = photo.sha256, runId = "other", content = "OTHER_OWNER_CANARY", question = "", createdAt = 2))
            db.worldAlbum().add(photo.copy(id = 3, sha256 = "b".repeat(64), file = "different.jpg"))
            db.worldAlbum().add(WorldAlbumLookEntity(companionId = owner.id, photoId = 3, photoSha256 = "b".repeat(64), runId = "different", content = "OTHER_PHOTO_CANARY", question = "", createdAt = 2))
            note = "REVISIT_A"; manual()
            check(requests.size == 3 && db.worldAlbum().looks(owner.id).size == 3 && attempts() == 2)
            check(requests.last().contains("OLD_VIEW_A") && !requests.last().contains("OTHER_OWNER_CANARY") && !requests.last().contains("OTHER_PHOTO_CANARY"))
            checks += "manual revisit still works and only carries the same TA's same-pixel confirmed memory"
            db.worldAlbum().add(photo.copy(id = 4, file = "duplicate.jpg", createdAt = 2))
            library.browseAlbumInBackground(owner.id, owner.createdAt) { true }
            check(requests.size == 3 && attempts() == 2)
            checks += "duplicate import does not reset the automatic seen state"
            val fresh = photo.copy(id = 5, sha256 = "c".repeat(64), file = "fresh.jpg", caption = "FRESH_PHOTO")
            db.worldAlbum().add(fresh); choice = null
            library.browseAlbumInBackground(owner.id, owner.createdAt) { true }
            check(requests.size == 4 && db.worldAlbum().looks(owner.id).size == 3)
            check(requests.last().contains("FRESH_PHOTO") && !requests.last().contains("CAPTION_A"))
            checks += "new photos become candidates and the model may decline without creating a view"
            choice = 5; note = ""; library.browseAlbumInBackground(owner.id, owner.createdAt) { true }
            check(requests.size == 6 && db.worldAlbum().looks(owner.id).any { it.photoId == 5L && it.content.isEmpty() })
            library.browseAlbumInBackground(owner.id, owner.createdAt) { true }; check(requests.size == 6)
            checks += "confirmed viewing without a comment is remembered and not automatically repeated"
            db.world().put(WorldReadingStateEntity(owner.id, LocalDate.now().toEpochDay(), 0))
            val failed = photo.copy(id = 6, sha256 = "d".repeat(64), file = "fail.jpg")
            db.worldAlbum().add(failed); choice = 6; reject = true
            library.browseAlbumInBackground(owner.id, owner.createdAt) { true }
            check(requests.size == 8 && attempts() == 0 && db.worldAlbum().looks(owner.id).none { it.photoId == 6L })
            check(WorldAlbumConsent.candidates(db.worldAlbum().photos(owner.id), db.worldAlbum().looks(owner.id)).single().id == 6L)
            checks += "failed actual viewing refunds quota and does not falsely mark pixels seen"
            reject = false
            library.browseAlbumInBackground(owner.id, owner.createdAt) { false }
            check(requests.size == 8 && attempts() == 0)
            checks += "revoked permission prevents model requests"
            db.worldAlbum().deletePhoto(6, owner.id)
            scheduler.setEnabled(owner, true)
            val due = db.worldAlbum().schedule(owner.id)!!.copy(nextAt = System.currentTimeMillis() - 1)
            db.worldAlbum().put(due); check(scheduler.run(owner.id, due.revision, due.nextAt))
            check(requests.size == 8 && attempts() == 0 && db.worldAlbum().schedule(owner.id)!!.nextAt > due.nextAt)
            check(scheduler.run(owner.id, due.revision, due.nextAt)); check(requests.size == 8)
            checks += "real scheduler advances idle tickets without network, quota or stale-worker replay"
            slow = true; note = "CANCELLED_VIEW"; library.startAlbum(owner.id, owner.createdAt, photo)
            withTimeout(10000) { while (requests.size < 9) delay(10) }; library.cancel(owner.id)
            withTimeout(10000) { while (owner.id in library.busy.value) delay(10) }
            check(attempts() == 0 && db.worldAlbum().looks(owner.id).none { it.content == "CANCELLED_VIEW" })
            checks += "cancelled revisit refunds quota and preserves confirmed history"
        } finally {
            scheduler.stopAll(); library.stopAll(); secrets.setKey(base, null); db.close()
            http.dispatcher.executorService.shutdownNow(); http.connectionPool.evictAll()
        }
    }

    private suspend fun exerciseChat() {
        val c = (application as CleosApp).container
        val db = Room.inMemoryDatabaseBuilder(applicationContext, AppDatabase::class.java).build()
        val chatBase = "https://album-chat-qa.invalid/v1"
        val visionBase = "https://album-vision-qa.invalid/v1"
        val vision = ChatVisionSettings(true, visionBase, "synthetic-vision")
        val owner = CompanionEntity(id = 991301, name = "相册聊天测试", createdAt = 1, apiBaseUrl = chatBase, apiModel = "synthetic-chat")
        val other = owner.copy(id = 991302)
        val calls = AtomicInteger()
        val readings = AtomicInteger()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val payload = JSONObject(Buffer().also { chain.request().body!!.writeTo(it) }.readUtf8())
            val input = payload.getJSONArray("messages")
            val messages = input.toString()
            val pictures = (0 until input.length()).flatMap { index ->
                val parts = input.getJSONObject(index).optJSONArray("content") ?: return@flatMap emptyList()
                (0 until parts.length()).mapNotNull { parts.getJSONObject(it).optJSONObject("image_url")?.getString("url") }
            }
            val delta = JSONObject()
            var finish = "stop"
            when (chain.request().url.host) {
                "album-vision-qa.invalid" -> {
                    check(readings.getAndIncrement() == 0 && pictures.single().startsWith("data:image/jpeg;base64,") && messages.contains("OWNER_CAPTION"))
                    delta.put("content", "一张合成蓝色测试图片")
                }
                "album-chat-qa.invalid" -> {
                    check(pictures.isEmpty() && !messages.contains("OTHER_OWNER_CAPTION"))
                    check(payload.getJSONArray("tools").toString().contains("shared_album"))
                    val stage = calls.getAndIncrement()
                    if (stage == 4) {
                        check(messages.contains("已将一张共享相册照片发到当前聊天"))
                        delta.put("content", "已经看过，也把照片发到这里了。")
                    } else {
                        val args = when (stage) {
                            0 -> """{"action":"list"}"""
                            1 -> """{"action":"look","id":2}"""
                            2 -> """{"action":"look","id":1}"""
                            3 -> """{"action":"send","id":1}"""
                            else -> error("Unexpected chat round")
                        }
                        if (stage == 1) check(messages.contains("OWNER_CAPTION") && !messages.contains("REVOKED_CAPTION"))
                        if (stage == 2) check(messages.contains("请用本次相册列表返回的照片编号"))
                        if (stage == 3) check(messages.contains("一张合成蓝色测试图片"))
                        val call = JSONObject().put("index", 0).put("id", "qa-chat-album-$stage").put("type", "function")
                            .put("function", JSONObject().put("name", "shared_album").put("arguments", args))
                        delta.put("tool_calls", JSONArray().put(call))
                        finish = "tool_calls"
                    }
                }
                else -> error("QA must not contact live services")
            }
            val event = JSONObject().put("choices", JSONArray().put(JSONObject().put("delta", delta).put("finish_reason", finish)))
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("data: $event\n\ndata: [DONE]\n\n".toResponseBody("text/event-stream".toMediaType())).build()
        }.build()
        val diagnostics = mutableListOf<String>()
        val client = ChatClient(http, diagnostic = { diagnostics += it })
        val album = WorldAlbum(db, c.images, beforeChange = { _, _ -> }, discard = { c.images.delete(listOf(it)) })
        val recaps = Recaps(db, c.settings, c.secrets, client, scope)
        val companions = Companions(db, c.settings, c.secrets, c.images)
        val repository = ChatRepository(db, c.settings, c.secrets, client, c.tools, c.images, companions,
            recaps, c.mcp, c.transcriber, c.speaker, scope, sharedAlbum = { album }, albumGalleryAllowed = { !it.fromGallery })
        val files = mutableListOf<String>()
        try {
            c.secrets.setKey(chatBase, "SYNTHETIC_ONLY")
            c.secrets.setKey(visionBase, "SYNTHETIC_ONLY")
            c.settings.setChatVision(owner.id, owner.createdAt, vision)
            db.companions().insert(owner)
            db.companions().insert(other)
            db.conversations().insert(ConversationEntity(id = owner.id, title = "相册聊天测试", companionId = owner.id, createdAt = 1, updatedAt = 1))
            val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.BLUE) }
            val bytes = ByteArrayOutputStream().use { out ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
                out.toByteArray()
            }
            bitmap.recycle()
            val stored = c.images.import(bytes, "image/png", 960, prefix = "qa-chat-album-")
            files += stored.file
            val source = c.images.file(stored.file)
            val photo = WorldAlbumPhotoEntity(1, owner.id, stored.file, stored.width, stored.height, WorldPictureData.digest(source), "OWNER_CAPTION", 1)
            db.worldAlbum().add(photo)
            db.worldAlbum().add(photo.copy(id = 2, companionId = other.id, file = "qa-album-other.jpg", caption = "OTHER_OWNER_CAPTION"))
            db.worldAlbum().add(photo.copy(id = 3, fromGallery = true, file = "qa-album-revoked.jpg", caption = "REVOKED_CAPTION"))
            check(repository.send(owner.id, "看看共享相册，然后发一张最近的照片给我"))
            withTimeout(30_000) {
                while (repository.busy(owner.id) || db.messages().forFavorite(owner.id).none { it.role == "assistant" }) delay(50)
            }
            val rows = db.messages().forFavorite(owner.id)
            check(calls.get() == 5 && readings.get() == 1 && rows.none { it.error != null }) {
                "Chat rounds=${calls.get()}, vision rounds=${readings.get()}, rows=${rows.map { listOf(it.role, it.error, it.note, it.content.take(180)) }}, diagnostics=$diagnostics"
            }
            val picture = rows.flatMap { MessageImages.decode(it.images) }.single()
            files += picture.file
            check(picture.source == "共享相册" && picture.file != stored.file && c.images.file(picture.file).readBytes().contentEquals(source.readBytes()))
            checks += "private chat lists only its authorized album, reads the selected pixels through configured vision, and sends an independent image copy"
        } finally {
            repository.stopAll()
            c.settings.setChatVision(owner.id, owner.createdAt, ChatVisionSettings())
            c.secrets.setKey(chatBase, null)
            c.secrets.setKey(visionBase, null)
            c.images.delete(files)
            db.close()
            http.dispatcher.executorService.shutdownNow()
            http.connectionPool.evictAll()
        }
    }
}
