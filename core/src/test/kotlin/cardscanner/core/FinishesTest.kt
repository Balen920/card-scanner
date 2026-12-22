package cardscanner.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FinishesTest {
    private fun prices(vararg finishes: String) = finishes.mapIndexed { i, f -> FinishPrice(f, 100 + i) }
    private fun pick(foil: Boolean, vararg finishes: String) = Finishes.pick(prices(*finishes), foil)?.finish

    @Test fun `Magic - normal or foil`() {
        assertEquals("Normal", pick(false, "Foil", "Normal"))
        assertEquals("Foil", pick(true, "Normal", "Foil"))
    }

    @Test fun `Pokemon common - foil means the reverse holo`() {
        assertEquals("Normal", pick(false, "Normal", "Reverse Holofoil"))
        assertEquals("Reverse Holofoil", pick(true, "Normal", "Reverse Holofoil"))
    }

    @Test fun `Pokemon holo rare - the ordinary version is already holo`() {
        assertEquals("Holofoil", pick(false, "Reverse Holofoil", "Holofoil"))
        assertEquals("Reverse Holofoil", pick(true, "Reverse Holofoil", "Holofoil"))
        assertEquals("Holofoil", pick(false, "Holofoil"))
        assertEquals("Holofoil", pick(true, "Holofoil"))
    }

    @Test fun `Lorcana - cold foil`() {
        assertEquals("Normal", pick(false, "Cold Foil", "Normal"))
        assertEquals("Cold Foil", pick(true, "Cold Foil", "Normal"))
    }

    @Test fun `old Pokemon - unlimited unless chosen otherwise`() {
        assertEquals("Unlimited", pick(false, "1st Edition", "Unlimited"))
        assertEquals("Unlimited Holofoil", pick(false, "1st Edition Holofoil", "Unlimited Holofoil"))
    }

    @Test fun `a card without a foil keeps its only finish`() = assertEquals("Normal", pick(true, "Normal"))

    @Test fun `a finish nobody thought of still works`() = assertEquals("Galaxy", pick(false, "Galaxy"))

    private fun closest(finish: String, vararg available: String) = Finishes.closest(prices(*available), finish)?.finish

    @Test fun `another printing keeps the finish, or the nearest thing to it`() {
        assertEquals("Foil", closest("Foil", "Normal", "Foil"))
        assertEquals("Normal", closest("Foil", "Normal"))
        assertEquals("Reverse Holofoil", closest("Foil", "Holofoil", "Reverse Holofoil"))
        assertEquals("Cold Foil", closest("Reverse Holofoil", "Normal", "Cold Foil"))
        assertEquals("Holofoil", closest("Normal", "Holofoil", "Reverse Holofoil"))
        assertEquals("Normal", closest("Holofoil", "Normal", "Reverse Holofoil"))
    }

    @Test fun `a card without any finish`() = assertNull(Finishes.pick(emptyList(), false))
}

class MoneyTest {
    @Test fun `dollars and cents`() {
        assertEquals("$0.05", formatCents(5))
        assertEquals("$2.00", formatCents(200))
        assertEquals("$1,234.50", formatCents(123_450))
        assertEquals("$1,234,567.89", formatCents(123_456_789L))
    }

    @Test fun `no price is not zero`() = assertEquals("No price", formatCents(null as Int?))

    @Test fun `typed prices are understood however they are written`() {
        assertEquals(200, parseDollars("2"))
        assertEquals(250, parseDollars("2.5"))
        assertEquals(250, parseDollars(" $2,50 "))
        assertEquals(5, parseDollars(".05"))
        assertEquals(1299, parseDollars("12.99"))
        assertEquals(123_450, parseDollars("1,234.50"))
    }

    @Test fun `things that are not a price are refused`() {
        for (text in listOf("", " ", "$", "abc", "2.555", "-3", "1.2.3", "99999999")) assertNull(text, parseDollars(text))
    }
}
