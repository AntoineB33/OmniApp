package org.example.project

import org.example.project.scheduler.sync.SupabaseConfig
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * `docs/invariants/sync-and-accounts.md` § *The server a device syncs with*: the server built into the app is the one
 * `scripts/accounts.env` names, else the OmniApp project — so a phone built from its owner's checkout needs nothing typed.
 */
class BuiltInServerTest {
    @Test
    fun aBuildNamingNoServerHasTheOmniAppProject() {
        assertEquals(SupabaseConfig.OMNIAPP_PROJECT, SupabaseConfig.builtIn("", ""))
    }

    @Test
    fun aBuildNamingAServerHasIt_asTypedOnTheSettingsPageWouldBe() {
        val built = SupabaseConfig.builtIn(" https://abcd.supabase.co/ ", " anon-key ")
        assertEquals(SupabaseConfig("https://abcd.supabase.co", "anon-key"), built)
        assertEquals(SupabaseConfig.typed("https://abcd.supabase.co", "anon-key"), built)
    }

    @Test
    fun aServerChosenOnTheSettingsPageStillWins() {
        val chosen = SupabaseConfig("https://mine.supabase.co", "k")
        val store =
            object : org.example.project.scheduler.persistence.ServerChoiceStore {
                override fun loadServerChoice(): SupabaseConfig? = chosen

                override fun saveServerChoice(config: SupabaseConfig?) = Unit
            }
        assertEquals(chosen, SupabaseConfig.chosen(store))
        assertEquals(SupabaseConfig.DEFAULT, SupabaseConfig.chosen(null))
    }
}
