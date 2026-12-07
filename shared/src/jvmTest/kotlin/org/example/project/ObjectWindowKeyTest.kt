package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.ui.ObjectWindowKey

class ObjectWindowKeyTest {
    @Test
    fun object_window_keys_keep_legacy_identity_and_round_trip_search_configuration() {
        val legacy = ObjectWindowKey.decode("object:TaskEdit:template:task-1")
        assertEquals(ObjectWindowKey(ObjectWindowKey.Kind.TaskEdit, "task-1", template = true), legacy)
        assertNull(legacy?.searchConfig)

        val config = SearchDomain.Config(query = "tea: coffee").encode()
        val key = ObjectWindowKey(ObjectWindowKey.Kind.TaskEdit, "task:1", template = true, searchConfig = config)
        assertEquals(key, ObjectWindowKey.decode(key.encode()))
    }
}
