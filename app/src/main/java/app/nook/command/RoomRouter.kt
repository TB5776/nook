package app.nook.command

/**
 * Spots requests meant for a Nook in another room: "announce dinner's ready in the kitchen", "tell the bedroom it's time
 * to get up", or "set a timer for ten minutes in the kitchen". Rooms are the ones the user's Nooks are in.
 */
object RoomRouter {
    sealed interface Route {
        /** Read [text] out on the Nooks in [room], or on every other Nook when null. */
        data class Announce(val text: String, val room: String?) : Route
        /** Carry out [text] on the Nook in [room], as if it had been heard there. */
        data class Forward(val text: String, val room: String) : Route
    }

    private val announce = Regex("^(?:announce|broadcast|make an announcement)(?: that)?[,:]? (.+)$")
    private val tellEveryone = Regex("^tell (?:everyone|everybody|the house|all the nooks)(?: that)?[,:]? (.+)$")
    private val tellRoom = Regex("^tell (?:the )?(.+)$")

    /**
     * [isCommand] says whether a sentence is something a Nook does by itself (a timer, music…), so that "the lights in the
     * kitchen" stays a smart home request and questions go to Gemini as usual. [own] is this Nook's room.
     */
    fun route(heard: String, rooms: List<String>, own: String, isCommand: (String) -> Boolean): Route? {
        val t = heard.trim().trimEnd('.', '!', '?').replace(Regex("\\s+"), " ").lowercase()
        // Longest first, so "the living room" isn't taken for "room".
        val known = rooms.map(::key).filter { it.isNotEmpty() }.distinct().sortedByDescending { it.length }

        announce.find(t)?.let { m ->
            val (text, room) = splitRoom(m.groupValues[1], known, " in ", " to ")
            return Route.Announce(sentence(text), room)
        }
        tellEveryone.find(t)?.let { return Route.Announce(sentence(it.groupValues[1]), null) }
        tellRoom.find(t)?.let { m ->
            val rest = m.groupValues[1]
            val room = known.firstOrNull { rest.startsWith("$it ") } ?: return@let
            val text = rest.removePrefix("$room ").removePrefix("that ").trim()
            if (text.isNotEmpty()) return Route.Announce(sentence(text), room)
        }
        val ownKey = key(own)
        for (room in known) {
            if (room == ownKey) continue
            for (joint in listOf(" in the ", " in ")) {
                if (!t.endsWith("$joint$room")) continue
                val text = t.removeSuffix("$joint$room").trim()
                if (text.isNotEmpty() && isCommand(text)) return Route.Forward(text, room)
            }
        }
        return null
    }

    /** "dinner's ready in the kitchen" → ("dinner's ready", "kitchen"), for a known room. */
    private fun splitRoom(text: String, known: List<String>, vararg joints: String): Pair<String, String?> {
        for (room in known) for (joint in joints) for (the in listOf("the ", "")) {
            val ending = "$joint$the$room"
            if (text.endsWith(ending) && text.length > ending.length) return text.removeSuffix(ending).trim() to room
        }
        return text to null
    }

    fun key(room: String) = room.trim().lowercase().removePrefix("the ").replace(Regex("\\s+"), " ")

    private fun sentence(text: String) = text.trim().replaceFirstChar(Char::uppercase)
}
