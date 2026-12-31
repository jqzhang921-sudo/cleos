package com.cleo.cleos.ui.chat

import com.cleo.cleos.data.AppSettings
import com.cleo.cleos.data.ChatNames
import com.cleo.cleos.data.db.*
import org.junit.Assert.*
import org.junit.Test

class GroupProfilesTest {
    private val ta = CompanionEntity(id = 7, name = "New", avatar = "new.jpg", apiModel = "", apiBaseUrl = "", createdAt = 10)
    private val member = GroupMemberEntity(3, 7, 0, "Old", "old.jpg", "A")
    private val row = GroupMessageEntity(groupId = 3, role = "assistant", content = "Hello", createdAt = 12,
        speakerId = 7, speakerName = "Old", speakerAvatar = "old.jpg", speakerEmoji = "A")
    private val settings = AppSettings(userName = "Me", chatRemarks = mapOf(ChatNames.key(ta) to "Local"))

    @Test fun currentProfileIsSharedWithoutChangingHistory() {
        val profiles = GroupProfiles(listOf(ta), settings)
        assertEquals("Local", profiles.choices.single().name)
        assertEquals(member.copy(name = "Local", avatar = "new.jpg", emoji = null), profiles.member(member))
        assertEquals(row.copy(speakerName = "Local", speakerAvatar = "new.jpg", speakerEmoji = null), profiles.message(row))
        assertEquals("Me", profiles.message(row.copy(role = "user", speakerId = null)).speakerName)
        assertEquals("Old", row.speakerName)
        assertEquals("New", ta.name)
    }

    @Test fun clearingAvatarAndRemarkDoesNotBringBackOldPicture() {
        val profiles = GroupProfiles(listOf(ta.copy(avatar = null, avatarEmoji = "B")), AppSettings())
        assertNull(profiles.member(member).avatar)
        assertEquals("B", profiles.message(row).speakerEmoji)
        assertNull(profiles.message(row).speakerAvatar)
        assertEquals("New", profiles.message(row).speakerName)
    }

    @Test fun archivedMessagesSurviveDeletionAndLaterIdReuse() {
        val profiles = GroupProfiles(emptyList(), settings)
        assertEquals(member, profiles.member(member))
        assertEquals(row, profiles.message(row))
        assertEquals(row, GroupProfiles(listOf(ta.copy(createdAt = 20)), settings).message(row))
    }

    @Test fun onlyAdjacentMessagesFromSameMemberShareOneFace() {
        assertFalse(showGroupFace(row, row.copy(id = 2), false))
        assertTrue(showGroupFace(row, row.copy(id = 2), true))
        assertTrue(showGroupFace(row, row.copy(speakerId = 8), false))
        assertTrue(showGroupFace(row, row.copy(createdAt = 700000L), false))
        assertTrue(showGroupFace(row, null, false))
    }
}
