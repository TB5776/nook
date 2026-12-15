package app.nook.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** A running timer or a pending reminder. Times are wall-clock, so they survive a reboot. */
data class Item(
    val id: Long,
    val kind: Kind,
    /** Timer name (may be empty), or what to be reminded of. */
    val label: String,
    val dueAt: Long,
    val length: Long = 0,
    /** Set once it has gone off and is waiting to be dismissed. */
    val ringing: Boolean = false,
    /** How much was left when it was paused, or null if it's running. [dueAt] means nothing while this is set. */
    val pausedLeft: Long? = null,
) {
    val paused get() = pausedLeft != null

    fun left(now: Long) = pausedLeft ?: (dueAt - now)

    /** Does nothing to one that has already gone off. */
    fun paused(yes: Boolean, now: Long) = when {
        ringing || yes == paused -> this
        yes -> copy(pausedLeft = (dueAt - now).coerceAtLeast(1))
        else -> copy(dueAt = now + left(now), pausedLeft = null)
    }

    enum class Kind { TIMER, REMINDER }
}

/** Saves every change straight away. Main thread only. */
class Schedule(context: Context) {
    private val store = context.getSharedPreferences("schedule", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(read())
    val items = state.asStateFlow()

    fun add(kind: Item.Kind, label: String, dueAt: Long, length: Long = 0): Item {
        val item = Item((state.value.maxOfOrNull { it.id } ?: 0) + 1, kind, label, dueAt, length)
        save(state.value + item)
        return item
    }

    /** Marks everything that is due as ringing, and returns just the ones that weren't already. */
    fun ringDue(now: Long): List<Item> {
        val due = state.value.filter { !it.ringing && !it.paused && it.dueAt <= now }
        if (due.isNotEmpty()) save(state.value.map { if (it in due) it.copy(ringing = true) else it })
        return due
    }

    fun remove(which: (Item) -> Boolean): List<Item> {
        val (gone, kept) = state.value.partition(which)
        if (gone.isNotEmpty()) save(kept)
        return gone
    }

    fun pause(ids: List<Long>, yes: Boolean, now: Long) = save(state.value.map { if (it.id in ids) it.paused(yes, now) else it })

    private fun save(items: List<Item>) {
        state.value = items.sortedBy { it.dueAt }
        store.edit { putString("items", write(state.value)) }
    }

    private fun read(): List<Item> = try {
        parse(store.getString("items", null) ?: "[]")
    } catch (_: JSONException) {
        emptyList()
    }

    companion object {
        internal fun write(items: List<Item>): String = JSONArray(items.map {
            JSONObject().put("id", it.id).put("kind", it.kind.name).put("label", it.label)
                .put("dueAt", it.dueAt).put("length", it.length).put("ringing", it.ringing).putOpt("pausedLeft", it.pausedLeft)
        }).toString()

        internal fun parse(text: String): List<Item> = JSONArray(text).let { array ->
            (0 until array.length()).map { array.getJSONObject(it) }.map {
                Item(it.getLong("id"), Item.Kind.valueOf(it.getString("kind")), it.getString("label"),
                    it.getLong("dueAt"), it.getLong("length"), it.getBoolean("ringing"), if (it.has("pausedLeft")) it.getLong("pausedLeft") else null)
            }
        }
    }
}
