package com.anigui.app.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FriendLibraryPayloadTest {

    @Test
    fun parsesSanitizedFriendLibraryWithReferencedCatalogOnly() {
        val json = JSONObject(
            """
            {
              "ok": true,
              "friend": {
                "id": "alice",
                "name": "Alice",
                "avatar": null
              },
              "updated_at": 1700000456,
              "library": {
                "version": 1,
                "status_lists": [
                  { "id": "watching", "name": "Watching", "is_default": true, "items": ["21"] },
                  { "id": "completed", "name": "Completed", "is_default": true, "items": [] },
                  { "id": "plan_to_watch", "name": "Plan to Watch", "is_default": true, "items": [] }
                ],
                "collections": [
                  { "id": "favorites", "name": "Favorites", "items": ["21"] }
                ],
                "catalog": {
                  "21": {
                    "anime_id": "21::",
                    "anilist_id": "21",
                    "title": "One Piece",
                    "average_score": 89
                  }
                }
              }
            }
            """.trimIndent()
        )

        val payload = FriendLibraryPayload.fromJson(json)
        assertEquals("alice", payload.friend.id)
        assertEquals("Alice", payload.friend.name)
        assertEquals(1700000456L, payload.updatedAt)
        assertEquals(3, payload.library.statusLists.size)
        assertEquals(listOf("21"), payload.library.statusLists.first().items)
        assertEquals(1, payload.library.collections.size)
        assertEquals(listOf("21"), payload.library.collections.first().items)
        assertEquals("One Piece", payload.library.catalog["21"]?.title)
    }

    @Test
    fun preservesEmptyCollectionsWhenFriendDeletedAllCollections() {
        val json = JSONObject(
            """
            {
              "ok": true,
              "friend": { "id": "bob", "name": "Bob" },
              "updated_at": 0,
              "library": {
                "version": 1,
                "status_lists": [
                  { "id": "watching", "name": "Watching", "is_default": true, "items": [] }
                ],
                "collections": [],
                "catalog": {}
              }
            }
            """.trimIndent()
        )

        val payload = FriendLibraryPayload.fromJson(json)
        assertEquals(1, payload.library.statusLists.size)
        assertEquals("watching", payload.library.statusLists.first().id)
        assertTrue(payload.library.collections.isEmpty())
        assertTrue(payload.library.catalog.isEmpty())
    }

    @Test
    fun preservesHiddenDefaultListsAndCollectionsWhenFilteredByServer() {
        val json = JSONObject(
            """
            {
              "ok": true,
              "friend": { "id": "charlie", "name": "Charlie" },
              "updated_at": 1700000999,
              "library": {
                "version": 1,
                "status_lists": [
                  { "id": "completed", "name": "Completed", "is_default": true, "items": ["21"] }
                ],
                "collections": [],
                "catalog": {
                  "21": { "anime_id": "21::", "anilist_id": "21", "title": "One Piece" }
                }
              }
            }
            """.trimIndent()
        )

        val payload = FriendLibraryPayload.fromJson(json)
        assertEquals(listOf("completed"), payload.library.statusLists.map { it.id })
        assertTrue(payload.library.collections.isEmpty())
        assertEquals("One Piece", payload.library.catalog["21"]?.title)
    }
}
