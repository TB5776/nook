package app.nook

import app.nook.command.RoomRouter
import app.nook.command.RoomRouter.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RoomRouterTest {
    private val rooms = listOf("Kitchen", "Living room", "Bedroom")
    private val commands = setOf("set a timer for ten minutes", "play some jazz", "pause")
    private fun route(heard: String, own: String = "Bedroom") = RoomRouter.route(heard, rooms, own) { it in commands }

    @Test fun announcesToARoom() {
        assertEquals(Route.Announce("Dinner's ready", "kitchen"), route("Announce dinner's ready in the kitchen"))
        assertEquals(Route.Announce("Film's starting", "living room"), route("announce that film's starting to the living room."))
    }

    @Test fun announcesEverywhere() {
        assertEquals(Route.Announce("Dinner's ready", null), route("announce dinner's ready"))
        assertEquals(Route.Announce("We're leaving", null), route("tell everyone that we're leaving"))
        // "in the garden" isn't a room with a Nook, so it's part of the message.
        assertEquals(Route.Announce("The cat is in the garden", null), route("announce the cat is in the garden"))
    }

    @Test fun tellsARoom() {
        assertEquals(Route.Announce("It's time to get up", "bedroom"), route("tell the bedroom it's time to get up", own = "Kitchen"))
        assertNull(route("tell me a joke"))
    }

    @Test fun forwardsCommandsToAnotherRoom() {
        assertEquals(Route.Forward("set a timer for ten minutes", "kitchen"), route("set a timer for ten minutes in the kitchen"))
        assertEquals(Route.Forward("play some jazz", "living room"), route("play some jazz in the living room"))
    }

    @Test fun leavesEverythingElseAlone() {
        // Its own room: just do it here.
        assertNull(route("set a timer for ten minutes in the bedroom"))
        // Not a Nook command, e.g. smart home or a question.
        assertNull(route("turn off the lights in the kitchen"))
        assertNull(route("what's the temperature in the kitchen"))
        assertNull(route("set a timer for ten minutes"))
        assertNull(RoomRouter.route("announce", rooms, "Bedroom") { true })
    }
}
