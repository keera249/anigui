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

    @Test
    fun handlesNullAndMissingFieldsWithoutCrashing() {
        val json = JSONObject(
            """
            {
              "ok": true,
              "friend": {
                "id": "dana",
                "name": null,
                "avatar": null
              },
              "updated_at": null,
              "library": null
            }
            """.trimIndent()
        )

        val payload = FriendLibraryPayload.fromJson(json)
        assertEquals("dana", payload.friend.id)
        assertEquals("dana", payload.friend.name)
        assertEquals(null, payload.friend.avatar)
        assertEquals(0L, payload.updatedAt)
        assertTrue(payload.library.statusLists.isEmpty())
        assertTrue(payload.library.collections.isEmpty())
        assertTrue(payload.library.catalog.isEmpty())
    }

    @Test
    fun deduplicatesItemsFiltersNullArrayEntriesAndParsesStringifiedLibrary() {
        val innerLib = """
            {
              "version": 1,
              "status_lists": [
                { "id": "watching", "name": null, "items": ["21", null, "21", "  ", "16498"] },
                { "id": "watching", "name": "Duplicate", "items": ["999"] },
                { "id": "", "name": "BlankId", "items": ["1"] }
              ],
              "collections": [
                { "id": "fav", "name": "Favs", "items": ["21", null, "21"] },
                { "id": "fav", "name": "DupFav", "items": ["888"] }
              ],
              "catalog": {
                "21": {
                  "anime_id": "21::",
                  "anilist_id": "21",
                  "title": "One Piece",
                  "english_title": null,
                  "average_score": "invalid",
                  "genres": ["Action", null, "  "]
                },
                "bad_entry": "not_an_object"
              }
            }
        """.trimIndent()
        val json = JSONObject().apply {
            put("ok", true)
            put("friend", JSONObject().put("id", "erin").put("name", "Erin"))
            put("updated_at", 12345L)
            put("library", innerLib)
        }

        val payload = FriendLibraryPayload.fromJson(json)
        assertEquals("erin", payload.friend.id)
        assertEquals("Erin", payload.friend.name)
        assertEquals(1, payload.library.statusLists.size)
        assertEquals("watching", payload.library.statusLists.first().name)
        assertEquals(listOf("21", "16498"), payload.library.statusLists.first().items)
        assertEquals(1, payload.library.collections.size)
        assertEquals(listOf("21"), payload.library.collections.first().items)
        val entry = payload.library.catalog["21"]!!
        assertEquals("", entry.englishTitle)
        assertEquals(null, entry.averageScore)
        assertEquals(listOf("Action"), entry.genres)
    }

    @Test
    fun handlesCompletelyEmptyPrivateFriendLibrary() {
        val json = JSONObject(
            """
            {
              "ok": true,
              "friend": { "id": "private_user", "name": "Private User" },
              "updated_at": 55,
              "library": {
                "version": 1,
                "status_lists": [],
                "collections": [],
                "catalog": {}
              }
            }
            """.trimIndent()
        )

        val payload = FriendLibraryPayload.fromJson(json)
        assertTrue(payload.library.statusLists.isEmpty())
        assertTrue(payload.library.collections.isEmpty())
        assertTrue(payload.library.catalog.isEmpty())
    }

    @Test
    fun parsesLockedProfilePayloadWithoutLeakingLibraryOrHistory() {
        val json = JSONObject(
            """
            {
              "ok": true,
              "locked": true,
              "profile": {
                "id": "bob",
                "username": "bob",
                "display_name": "Bob",
                "avatar_url": null
              }
            }
            """.trimIndent()
        )
        val payload = FriendLibraryPayload.fromJson(json)
        assertTrue(payload.locked)
        assertEquals("bob", payload.friend.id)
        assertEquals("Bob", payload.friend.name)
        assertTrue(payload.library.statusLists.isEmpty())
        assertTrue(payload.library.collections.isEmpty())
        assertTrue(payload.history.isEmpty())
    }
}
