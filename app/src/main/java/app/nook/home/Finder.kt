package app.nook.home

import app.nook.data.Apps

/** Works out which devices "the kitchen lights" are. */
object Finder {
    sealed interface Found {
        data class These(val devices: List<Device>) : Found
        /** Could be any of them. */
        data class Which(val devices: List<Device>) : Found
        data object Nothing : Found
    }

    private fun squash(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
    private val everything = setOf("everything", "all devices", "everything in the house")

    /** [here] is the room Nook is in, or empty. */
    fun find(said: String, devices: List<Device>, here: String): Found {
        var t = said.trim()
        // "the lights in the kitchen" is "the kitchen lights".
        Regex("(.+?) (?:in|on) (?:the |my )?(.+)").matchEntire(t)?.let { m ->
            if (devices.any { squash(it.room) == squash(m.groupValues[2]) }) t = "${m.groupValues[2]} ${m.groupValues[1]}".replace(Regex("\\b(?:the|my) "), "")
        }
        val all = Regex("\\b(?:all|every|both)\\b").containsMatchIn(t)
        t = t.replace(Regex("\\b(?:all|every|both|of|the|my|our)\\b"), " ").replace(Regex("\\s+"), " ").trim()
        if (t in everything || all && t.isEmpty()) return these(devices.filter { it.kind != Kind.THERMOSTAT })

        if (" and " in t) {
            // "the kitchen and bedroom lights": the last one's word belongs to them all.
            val kind = t.substringAfterLast(' ').takeIf { it in Kind.allWords }
            val parts = t.split(" and ").map { one(if (kind != null && one(it, all, devices, here) !is Found.These) "$it $kind" else it, all, devices, here) }
            if (parts.all { it is Found.These }) return these(parts.flatMap { (it as Found.These).devices }.distinct())
        }
        return one(t, all, devices, here)
    }

    private fun one(t: String, all: Boolean, devices: List<Device>, here: String): Found {
        if (t.isEmpty()) return Found.Nothing
        fun named(words: String) = devices.filter { squash(it.name) == squash(words) }
        named(t).takeIf { it.isNotEmpty() }?.let { same -> return these(same.filter { it.room == here }.ifEmpty { same }) }

        val last = t.substringAfterLast(' ')
        val kind = Kind.called(last)
        if (kind != null) {
            val which = t.removeSuffix(last).trim()
            // A lamp on a smart plug is still a lamp.
            val fitting = devices.filter { d -> d.kind == kind || d.kind == Kind.PLUG && d.name.lowercase().split(' ').any { it in kind.words } }
            if (which.isEmpty()) {
                val inRoom = fitting.filter { here.isNotEmpty() && it.room == here }
                return when {
                    all || fitting.size == 1 -> these(fitting)
                    inRoom.isNotEmpty() -> if (kind == Kind.LIGHT || inRoom.size == 1) these(inRoom) else Found.Which(inRoom)
                    fitting.isEmpty() -> Found.Nothing
                    last.endsWith("s") -> these(fitting)
                    else -> Found.Which(fitting)
                }
            }
            room(which, devices)?.let { room -> fitting.filter { it.room == room }.takeIf { it.isNotEmpty() }?.let { return these(it) } }
            named(which).takeIf { it.isNotEmpty() }?.let { return these(it) }
            Apps.match(which, fitting.map { it.name })?.let { return these(listOf(fitting[it])) }
            Apps.match(t, fitting.map { it.name })?.let { return these(listOf(fitting[it])) }
            return Found.Nothing
        }
        room(t, devices)?.let { room ->
            val there = devices.filter { it.room == room && it.kind != Kind.THERMOSTAT }
            return these(there.filter { it.kind == Kind.LIGHT }.ifEmpty { there })
        }
        return Apps.match(t, devices.map { it.name })?.let { these(listOf(devices[it])) } ?: Found.Nothing
    }

    /** Stricter than for names. Mixing up two rooms is worse than asking again. */
    private fun room(said: String, devices: List<Device>) = devices.map { it.room }.distinct().firstOrNull { it.isNotEmpty() && squash(it) == squash(said) }

    private fun these(devices: List<Device>) = if (devices.isEmpty()) Found.Nothing else Found.These(devices)
}
