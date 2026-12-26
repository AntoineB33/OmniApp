package org.example.project.scheduler.sync

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull
import org.example.project.scheduler.persistence.ActiveSessionRecord

/**
 * What the account holds that a device had not read ([RemoteSnapshotClient.pullAccount]), its values still sealed.
 *
 * The rows and the units are of one instant, or the units were read after the rows: a device sends its units first, so of
 * every row here the units it comes from are here too, or were read before.
 */
class AccountPull(
    /** `account_logout.logout_at`, epoch millis; null: no marker. */
    val logoutAt: Long?,
    val entities: List<EntityRow> = emptyList(),
    /** The highest revision read of the entity rows, or the one asked from. */
    val entityRevision: Long,
    val units: List<HistoryUnitRow> = emptyList(),
    val unitRevision: Long?,
    /** Null where none were asked for, or they could not be read. */
    val sessions: List<ActiveSessionRecord>? = null,
    val sessionRevision: Long,
    /** A page is full: there may be more rows or units after it. */
    val more: Boolean = false,
) {
    companion object {
        /** The answer of `pull_account` to [asked]; its shape is described in the migration (20261226000000). */
        internal fun of(answer: JsonObject, asked: PullAccountArgs): AccountPull {
            fun part(name: String) = answer[name] as? JsonObject
            fun JsonObject.long(name: String) = getValue(name).jsonPrimitive.long
            fun JsonObject.groups() = getValue("g").jsonArray.map { it.jsonArray }
            fun JsonArray.text(i: Int) = this[i].jsonPrimitive.content
            fun JsonArray.long(i: Int) = this[i].jsonPrimitive.long
            fun JsonArray.rows(i: Int) = this[i].jsonArray.map { it.jsonArray }
            val entities = part("e")
            val units = part("h")
            val sessions = part("s")
            return AccountPull(
                logoutAt = answer["l"]?.jsonPrimitive?.longOrNull,
                entities =
                    entities?.groups().orEmpty().flatMap { group ->
                        group.rows(1).map { row ->
                            val payload = row[1].jsonPrimitive.contentOrNull
                            EntityRow(group.text(0), row.text(0), payload, deleted = payload == null, revision = 0L, editedAt = row[2].jsonPrimitive.longOrNull)
                        }
                    },
                entityRevision = entities?.long("r") ?: asked.entitySince,
                units =
                    units?.groups().orEmpty().flatMap { group ->
                        group.rows(2).map { row ->
                            val seq = row.long(0)
                            val flags = row.long(1)
                            HistoryUnitRow(
                                deviceId = group.text(0),
                                category = group.text(1),
                                deviceSeq = seq,
                                // Its number says its date, but where the row says another.
                                timeMillis = if (row.size > 4) row.long(4) else seq / 1000,
                                chronoId = if (row.size > 4) row.long(5) else seq % 1000,
                                tainted = flags and 1L != 0L,
                                undone = flags and 2L != 0L,
                                dropped = flags and 4L != 0L,
                                window = row[2].jsonPrimitive.contentOrNull,
                                delta = row.text(3),
                            )
                        }
                    },
                unitRevision = units?.long("r") ?: asked.historySince,
                sessions =
                    if (!asked.sessions) null
                    else sessions?.groups().orEmpty().flatMap { group ->
                        group.rows(1).map { ActiveSessionRecord(group.text(0), it.long(0), it.long(1), it.long(2), it.text(3)) }
                    },
                sessionRevision = sessions?.long("r") ?: asked.sessionSince ?: 0L,
                more = listOfNotNull(entities, units).any { it.long("n") >= RemoteSnapshotClient.PAGE },
            )
        }
    }
}

/** What `pull_account` is asked: an argument left null is not sent, which is its default there. */
@Serializable
internal data class PullAccountArgs(
    @SerialName("p_device_id") val deviceId: String,
    /** The entity rows written after this revision. */
    @SerialName("p_entity_since") val entitySince: Long,
    /** The units written after this revision; null: none. */
    @SerialName("p_history_since") val historySince: Long? = null,
    /** Every device's live entity rows, no tombstone. */
    @SerialName("p_full") val full: Boolean = false,
    /** The sessions written after this revision; null: those ending at or after [sessionFrom]; both null: none. */
    @SerialName("p_session_since") val sessionSince: Long? = null,
    @SerialName("p_session_from") val sessionFrom: Long? = null,
) {
    val sessions: Boolean get() = sessionSince != null || sessionFrom != null
}
