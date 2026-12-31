package com.cleo.cleos.ai

import com.cleo.cleos.data.*
import com.cleo.cleos.data.db.CompanionEntity
import com.cleo.cleos.data.db.MessageEntity
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class VideoPlanTest {
    @Test fun largeClipsDoNotUploadOriginalOrEnableHiddenTranscription() {
        val threshold = 5L * 1024 * 1024
        assertEquals(100L * 1024 * 1024, CHAT_VIDEO_LIMIT.toLong())
        for (mode in listOf(VideoMode.Auto, VideoMode.Native)) {
            val plan = VideoPlan(mode, FrameQuality.Detail, transcribe = true)
            assertEquals(VideoMode.Native, plan.forSize(true, threshold).route(true))
            for (bytes in listOf(threshold + 1, CHAT_VIDEO_LIMIT.toLong())) {
                val effective = plan.forSize(true, bytes)
                assertEquals(VideoMode.Frames, effective.route(true))
                assertFalse(effective.transcribe)
                assertEquals(FrameQuality.Detail, effective.quality)
                assertTrue(plan.hint(true, true, bytes).contains("不含声音"))
            }
        }
    }

    @Test fun explicitAudioAndFramePlansSurviveLargeAttachments() {
        for (mode in listOf(VideoMode.Frames, VideoMode.Audio, VideoMode.Auto)) {
            val plan = VideoPlan(mode, transcribe = true)
            assertEquals(plan, plan.forSize(false, CHAT_VIDEO_LIMIT.toLong()))
        }
        assertEquals(VideoMode.Frames, VideoPlan(VideoMode.Native).forSize(false, CHAT_VIDEO_LIMIT.toLong()).route(false))
    }

    @Test fun routesAndPrivacy() {
        val plan = VideoPlan()
        assertEquals(VideoMode.Native, plan.route(true))
        assertEquals(VideoMode.Frames, plan.route(false))
        assertFalse(plan.transcribe)
        assertEquals(VideoMode.Audio, plan.copy(mode = VideoMode.Audio).route(true))
        assertEquals(VideoMode.Native, plan.copy(mode = VideoMode.Native).route(false))
        assertEquals(VideoMode.Frames, plan.copy(mode = VideoMode.Frames).route(true))
    }

    @Test fun perCompanionOptions() {
        val plan = VideoPlan(VideoMode.Frames, FrameQuality.Detail, true)
        val saved = plan.save(emptySet(), "1:1")
        assertEquals(plan, VideoPlan.read(saved, "1:1"))
        assertEquals(VideoPlan(), VideoPlan.read(saved, "1:11"))
        assertEquals(1, VideoPlan().save(saved, "1:1").size)
    }

    private fun prompt(excerpt: VideoExcerpt? = null, native: Boolean = false, pictures: Boolean = true): ApiMessage {
        val ta = CompanionEntity(name = "测试", apiBaseUrl = "", apiModel = "", createdAt = 1)
        val video = MessageImage("cover.jpg", 100, 100, videoFile = "chat-video-a.mp4")
        val row = MessageEntity(id = 3, conversationId = 1, role = "user", content = "",
            createdAt = 1, images = MessageImages.encode(listOf(video)))
        return Prompt.messages(AppSettings(), ta, listOf(row), ZonedDateTime.now(), images = pictures,
            videoClips = if (native) mapOf(3L to "mp4") else emptyMap(),
            excerpts = if (excerpt != null) mapOf(3L to excerpt) else emptyMap()).last()
    }

    @Test fun videoOnlyMessageDoesNotRequireACaptionOrShipACover() {
        val direct = prompt(native = true)
        assertEquals(listOf("mp4"), direct.inputVideo)
        assertTrue(direct.images.isEmpty())
        val mixed = prompt(VideoExcerpt("0ms 800ms", listOf("first", "second"), "wav"))
        assertEquals(listOf("first", "second"), mixed.images)
        assertEquals(listOf("wav"), mixed.inputAudio)
        assertTrue(mixed.content.contains("800ms"))
        assertTrue(mixed.inputVideo.isEmpty())
    }

    @Test fun onlyDescriptionReachesTextModel() {
        val message = prompt(VideoExcerpt("猫在跑，转写：你好", emptyList()), pictures = false)
        assertTrue(message.content.contains("猫在跑"))
        assertTrue(message.images.isEmpty() && message.inputVideo.isEmpty() && message.inputAudio.isEmpty())
    }

    @Test fun ignoreCompressionNoise() {
        assertFalse(VideoDecoder.changed(intArrayOf(0), intArrayOf(0x020202)))
        assertTrue(VideoDecoder.changed(intArrayOf(0), intArrayOf(0xff0000)))
    }
}
