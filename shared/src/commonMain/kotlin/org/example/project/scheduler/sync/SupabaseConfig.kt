package org.example.project.scheduler.sync

/**
 * Connection settings for the Supabase project that backs cross-device sync (PRD §5 Persistence — the
 * offline-first remote mirror). The [anonKey] is the project's public "anon" JWT: it is safe to ship in
 * the client because every row is guarded by Postgres Row-Level Security (a signed-in user can only read
 * and write their own `scheduler_snapshot` row).
 *
 * [baseUrl] is the project root (no `/rest/v1` suffix); the client appends `/auth/v1/...` and
 * `/rest/v1/...` itself.
 */
data class SupabaseConfig(
    val baseUrl: String,
    val anonKey: String,
) {
    /** GoTrue auth endpoint base, e.g. `https://<ref>.supabase.co/auth/v1`. */
    val authUrl: String get() = "${baseUrl.trimEnd('/')}/auth/v1"

    /** PostgREST endpoint base, e.g. `https://<ref>.supabase.co/rest/v1`. */
    val restUrl: String get() = "${baseUrl.trimEnd('/')}/rest/v1"

    /** Realtime WebSocket endpoint, e.g. `wss://<ref>.supabase.co/realtime/v1/websocket` (http→ws, https→wss). */
    val realtimeUrl: String get() = baseUrl.trimEnd('/').replaceFirst("http", "ws") + "/realtime/v1/websocket"

    /**
     * Edge Function endpoint base, e.g. `https://<ref>.supabase.co/functions/v1`. Used only for the clean
     * screen-off short-circuit (PRD §15): the app calls `pause-cue` directly so the cue is armed at the lock
     * instant instead of waiting for the next `t_b` cron tick.
     */
    val functionsUrl: String get() = "${baseUrl.trimEnd('/')}/functions/v1"

    companion object {
        /**
         * User rule 2026-11-04 (docs/SERVER_SETUP.md): **the project this device syncs with** — the one chosen on its
         * Settings page ([ServerChoiceStore]), else the one built into the app ([DEFAULT]). Read once, when the client is
         * built: a choice made later takes effect at the next start.
         */
        fun chosen(store: Any?): SupabaseConfig =
            (store as? org.example.project.scheduler.persistence.ServerChoiceStore)?.loadServerChoice() ?: DEFAULT

        /**
         * The project at [baseUrl] with [anonKey], as typed on the Settings page — trimmed, the address without its
         * trailing slash — or null when it is no project's: an address that is not `https://`, or an empty key.
         */
        fun typed(baseUrl: String, anonKey: String): SupabaseConfig? {
            val url = baseUrl.trim().trimEnd('/')
            val key = anonKey.trim()
            if (!url.startsWith("https://") || url.length <= "https://".length || key.isEmpty() || url.any(Char::isWhitespace)) return null
            return SupabaseConfig(url, key)
        }

        /**
         * **The server built into the app**: the one `scripts/accounts.env` named when this build was made
         * (`SUPABASE_URL`, `SUPABASE_ANON_KEY`; `docs/SERVER_SETUP.md` step 6), else [OMNIAPP_PROJECT].
         */
        val DEFAULT: SupabaseConfig get() = builtIn(BuiltInServer.BASE_URL, BuiltInServer.ANON_KEY)

        /** The project a build names ([typed]), or [OMNIAPP_PROJECT] when it names none. */
        fun builtIn(baseUrl: String, anonKey: String): SupabaseConfig = typed(baseUrl, anonKey) ?: OMNIAPP_PROJECT

        /** The OmniApp Supabase project, its author's: built in when the build names no server of its own. */
        val OMNIAPP_PROJECT =
            SupabaseConfig(
                baseUrl = "https://itoaqbftjemovkzswiyu.supabase.co",
                anonKey =
                    "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9." +
                        "eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6Iml0b2FxYmZ0amVtb3ZrenN3aXl1Iiwicm9sZSI6ImFub24i" +
                        "LCJpYXQiOjE3ODI0NzE1ODQsImV4cCI6MjA5ODA0NzU4NH0." +
                        "ruJWPDi4XAbD8brDe_-wVQP1MVTkG9eSvhhae_6dIqs",
            )
    }
}
