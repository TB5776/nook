package app.nook

import app.nook.command.Command
import app.nook.command.Command.Home
import app.nook.command.CommandParser
import app.nook.home.*
import app.nook.home.Change.*
import app.nook.home.Finder.Found
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime

class HomeTest {
    private fun parse(s: String) = CommandParser.parse(s, LocalDateTime.of(2026, 12, 13, 15, 0))
    private fun check(vararg all: Pair<String, Command?>) = all.forEach { (said, want) -> assertEquals(said, want, parse(said)) }

    @Test fun understandsHomeRequests() = check(
        "Turn off the kitchen lights." to Home("the kitchen lights", Power(false)),
        "turn the fan on" to Home("the fan", Power(true)),
        "Hey Nook, switch the desk lamp off please" to Home("the desk lamp", Power(false)),
        "turn of the lights" to Home("the lights", Power(false)),
        "lights on" to Home("lights", Power(true)),
        "set the thermostat to twenty" to Home("the thermostat", Number(20.0)),
        "set the heating to 20.5 degrees" to Home("the heating", Target(20.5)),
        "turn the heating up to twenty one and a half" to Home("the heating", Number(21.5)),
        "turn the heating up" to Home("the heating", Step(true)),
        "turn down the heating" to Home("the heating", Step(false)),
        "dim the bedroom lights" to Home("the bedroom lights", Step(false)),
        "make the desk lamp brighter" to Home("the desk lamp", Step(true)),
        "set the desk lamp to 40%" to Home("the desk lamp", Level(40)),
        "dim the lights to ten percent" to Home("the lights", Level(10)),
        "set the bedroom light brightness to half" to Home("the bedroom light", Level(50)),
        "set the fan to low" to Home("the fan", Level(20)),
        "turn the lights blue" to Home("the lights", Paint(Shade.BLUE)),
        "set the ceiling light to warm white" to Home("the ceiling light", Paint(Shade.WARM)),
        "turn on the christmas tree" to Home("the christmas tree", Power(true), certain = false),
        "turn everything off" to Home("everything", Power(false), certain = false),
        "is the kitchen light on" to Command.HomeStatus("the kitchen light"),
        "what's the heating set to" to Command.HomeStatus("the heating"),
        "what's the temperature in the hallway" to Command.HomeTemperature("hallway"),
        "how warm is it in here" to Command.HomeTemperature(""),
    )

    @Test fun leavesOtherThingsAlone() {
        listOf("who invented the light bulb", "how do I dim a ceiling light", "how much does a fan cost to run", "what does it mean to turn on the charm offensive").forEach { assertNull(it, parse(it)) }
        assertFalse(parse("turn on the radio") is Home)
        assertFalse(parse("turn off the music") is Home)
        assertEquals(Command.VolumeStep(true), parse("turn it up"))
        assertEquals(Command.MuteMic, parse("turn off the mic"))
        assertFalse(parse("turn off the pasta timer") is Home)
        assertFalse(parse("play light my fire") is Home)
    }

    private fun light(id: String, name: String, room: String) = Device(id, name, room, Kind.LIGHT, on = true, level = 50)
    private val home = listOf(
        light("ceiling", "Ceiling light", "Bedroom"), light("desk", "Desk lamp", "Bedroom"), light("kitchen", "Kitchen light", "Kitchen"), light("strip", "Worktop strip", "Kitchen"),
        Device("tree", "Christmas tree", "Living Room", Kind.PLUG, on = false), Device("corner", "Corner lamp", "Living Room", Kind.PLUG, on = false),
        Device("heat", "Nest", "Hallway", Kind.THERMOSTAT, on = true, target = 20.0, current = 18.0),
    )
    private fun ids(said: String, here: String = "") = when (val f = Finder.find(said, home, here)) {
        is Found.These -> f.devices.joinToString(" ") { it.id }
        is Found.Which -> "which: " + f.devices.joinToString(" ") { it.id }
        Found.Nothing -> "nothing"
    }

    @Test fun findsWhatWasMeant() {
        assertEquals("kitchen strip", ids("the kitchen lights"))
        assertEquals("kitchen", ids("the kitchen light"))
        assertEquals("kitchen strip", ids("the lights in the kitchen"))
        assertEquals("ceiling desk kitchen strip", ids("the kitchen and bedroom lights").split(' ').sortedBy { i -> home.indexOfFirst { it.id == i } }.joinToString(" "))
        assertEquals("ceiling desk", ids("the lights", here = "Bedroom"))
        assertEquals("ceiling desk kitchen strip corner", ids("all the lights", here = "Bedroom"))
        assertEquals("ceiling desk kitchen strip corner", ids("the lights"))
        assertEquals("which: ceiling desk kitchen strip corner", ids("the light"))
        assertEquals("desk", ids("the desk light"))
        assertEquals("corner", ids("the corner lamp"))
        assertEquals("tree", ids("the christmas tree"))
        assertEquals("tree", ids("the tree"))
        assertEquals("heat", ids("the heating"))
        assertEquals("heat", ids("my nest"))
        assertEquals("ceiling desk", ids("the bedroom"))
        assertFalse("heat" in ids("everything"))
        assertEquals("nothing", ids("the garage lights"))
        assertEquals("nothing", ids("the charm"))
    }

    @Test fun onlyDoesWhatADeviceCan() {
        val lamp = home[1]; val nest = home.last(); val plug = home[4]
        assertEquals(Target(21.0), nest.settle(Step(true)))
        assertEquals(Target(19.0), nest.settle(Number(19.0)))
        assertEquals(Level(70), lamp.settle(Step(true)))
        assertEquals(Level(5), lamp.copy(level = 10).settle(Step(false)))
        assertEquals(Level(20), lamp.copy(on = false).settle(Step(true)))
        assertNull(lamp.settle(Paint(Shade.BLUE)))
        assertNull(lamp.copy(whites = true).settle(Paint(Shade.BLUE)))
        assertNotNull(lamp.copy(whites = true).settle(Paint(Shade.WARM)))
        val tv = Device("tv", "TV", "", Kind.TV, on = true, level = 25)
        assertEquals(Level(35), tv.settle(Step(true)))
        assertNull(tv.copy(on = false).settle(Step(true)))
        assertNull(plug.settle(Level(40)))
        assertEquals(false, lamp.with(Level(0)).on)
        assertEquals("20.5 degrees", degrees(20.46))
    }
}
