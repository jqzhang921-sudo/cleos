package com.cleo.cleos.ai

import com.cleo.cleos.data.db.MessageEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatAlbumTest {
    @Test fun albumRequestsGrantOnlyTheRequestedOperation() {
        assertEquals(true to false, access("打开共享相册看一下吧"))
        assertEquals(true to false, access("能翻翻相册吗？不用发照片。"))
        assertEquals(false to true, access("帮我从相册发一张照片给我看看"))
        assertEquals(false to true, access("别打开相册看，直接从共享相册发张照片给我"))
        assertEquals(true to true, access("看看共享相册，然后发一张最近的照片给我"))
        assertEquals(false to true, access("Could you send me a photo from our shared album?"))
    }

    @Test fun unrelatedMessagesAndOtherEntryPointsDoNotAuthorizeAlbumAccess() {
        assertNull(access("画一张雨夜书店的照片"))
        assertNull(access("共享相册在哪里？"))
        assertNull(access("先别看共享相册，也不要发照片"))
        assertNull(access("我想发一张照片到共享相册"))
        val row = user("看看共享相册")
        assertNull(ChatAlbumRequest.from(row.copy(role = "assistant")))
        assertNull(ChatAlbumRequest.from(row.copy(call = 1)))
        assertNull(ChatAlbumRequest.from(row.copy(letterId = 1)))
        assertFalse(ToolSpecs.offered(ToolGroup.entries.toSet()).any { it.name == ToolSpecs.sharedAlbum.name })
    }

    @Test fun explicitLinkedGalleryRequestsTargetOnlyTheLinkedGallery() {
        val request = requireNotNull(ChatAlbumRequest.from(user("看看已关联的手机图集里最新那张")))
        assertTrue(request.look)
        assertTrue(request.linkedOnly)
        assertFalse(request.send)
        assertFalse(requireNotNull(ChatAlbumRequest.from(user("看看共享相册"))).linkedOnly)
        assertNull(ChatAlbumRequest.from(user("先别看关联图集。")))
    }

    private fun access(text: String): Pair<Boolean, Boolean>? = ChatAlbumRequest.from(user(text))?.let { it.look to it.send }

    private fun user(text: String) = MessageEntity(conversationId = 1, role = "user", content = text, createdAt = 1)
}
