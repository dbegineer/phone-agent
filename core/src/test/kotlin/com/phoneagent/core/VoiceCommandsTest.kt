package com.phoneagent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCommandsTest {
    private fun p(s: String) = VoiceCommands.parse(s)

    @Test fun digestQuestions() {
        assertEquals(Command.Missed, p("What did I miss?"))
        assertEquals(Command.Missed, p("any new messages"))
        assertEquals(Command.Missed, p("catch me up"))
    }

    @Test fun needQuestions() {
        assertEquals(Command.Need, p("What do I need"))
        assertEquals(Command.Need, p("what should I order today"))
    }

    @Test fun singleItemWithQuantity() {
        assertEquals(Command.Bought(listOf(SpokenItem("milk", 1.0))), p("I bought 1 litre milk"))
        assertEquals(Command.Bought(listOf(SpokenItem("atta", 10.0))), p("bought 10 kg atta"))
        assertEquals(Command.Bought(listOf(SpokenItem("bread", 1.0))), p("we bought a loaf of bread"))
        assertEquals(Command.Bought(listOf(SpokenItem("atta", 0.5))), p("I got half a kg of atta"))
    }

    @Test fun multipleItemsAndDozens() {
        val c = p("I bought a dozen bananas, bread and 2 packs of curd") as Command.Bought
        assertEquals(
            listOf(SpokenItem("bananas", 12.0), SpokenItem("bread", null), SpokenItem("curd", 2.0)),
            c.items,
        )
        assertEquals(Command.Bought(listOf(SpokenItem("eggs", 24.0))), p("bought two dozen eggs"))
    }

    @Test fun itemWithoutQuantity() {
        assertEquals(Command.Bought(listOf(SpokenItem("milk", null))), p("just got some milk today"))
    }

    @Test fun ranOutEarly() {
        assertEquals(Command.RanOutEarly("cereal"), p("I ran out of cereal early"))
        assertEquals(Command.RanOutEarly("milk"), p("the milk ran out early"))
    }

    @Test fun awayDays() {
        assertEquals(Command.Away(3), p("we are away for three days"))
        assertEquals(Command.Away(5), p("travelling for 5 days"))
    }

    @Test fun unknownDoesNothing() {
        assertTrue(p("tell me a joke") is Command.Unknown)
        assertTrue(p("") is Command.Unknown)
        assertTrue(p("I bought") is Command.Unknown)
        assertTrue(p("I bought a dozen") is Command.Unknown)
        assertTrue(p("away for 500 days") is Command.Unknown)
    }
}
