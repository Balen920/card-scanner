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

    @Test fun `a card without any finish`() {
        assertNull(Finishes.pick(emptyList(), false))
        assertNull(Finishes.guess(emptyList(), Look()))
    }

    private fun guess(look: Look, vararg finishes: String) =
        Finishes.guess(prices(*finishes), look)!!.let { (if (it.guessed) "looks " else "") + it.price.finish }

    private fun shine(picture: Float, text: Float, whole: Float = maxOf(picture, text)) = Look(shine = Shine(whole, picture, text, light = 0.2f))

    @Test fun `with only one finish there is nothing to guess`() {
        assertEquals("Foil", guess(Look(), "Foil"))
        assertEquals("Normal", guess(shine(0.2f, 0.2f), "Normal"))
    }

    @Test fun `the printed mark tells foil Magic cards for certain`() {
        assertEquals("Foil", guess(Look(mark = true), "Normal", "Foil"))
        assertEquals("Normal", guess(Look(mark = false), "Normal", "Foil"))
        assertEquals("Normal", guess(Look(mark = false, shine = Shine(0.2f, 0.2f, 0.2f, 0.2f)), "Normal", "Foil"))
    }

    @Test fun `without a mark the shine decides`() {
        assertEquals("looks Foil", guess(shine(0.16f, 0.09f, whole = 0.12f), "Normal", "Foil"))
        assertEquals("looks Normal", guess(shine(0.05f, 0.06f), "Normal", "Foil"))
        assertEquals("looks Cold Foil", guess(shine(0.14f, 0.04f, whole = 0.08f), "Normal", "Cold Foil"))
        assertEquals("looks Normal", guess(shine(0.05f, 0.05f), "Normal", "Cold Foil"))
    }

    @Test fun `Pokemon - it matters where the card shines`() {
        assertEquals("looks Reverse Holofoil", guess(shine(0.05f, 0.15f), "Normal", "Reverse Holofoil"))
        assertEquals("looks Normal", guess(shine(0.05f, 0.05f), "Normal", "Reverse Holofoil"))
        assertEquals("looks Reverse Holofoil", guess(shine(0.05f, 0.15f), "Holofoil", "Reverse Holofoil"))
        assertEquals("looks Holofoil", guess(shine(0.15f, 0.05f), "Holofoil", "Reverse Holofoil"))
        assertEquals("looks Holofoil", guess(shine(0.05f, 0.05f), "Holofoil", "Reverse Holofoil"))
        assertEquals("looks Holofoil", guess(shine(0.15f, 0.05f), "Holofoil", "Normal"))
        assertEquals("looks Normal", guess(shine(0.05f, 0.05f), "Holofoil", "Normal"))
        assertEquals("looks Holofoil", guess(shine(0.15f, 0.05f), "Normal", "Holofoil", "Reverse Holofoil"))
        assertEquals("looks Reverse Holofoil", guess(shine(0.15f, 0.15f), "Normal", "Holofoil", "Reverse Holofoil"))
    }

    @Test fun `without evidence it is the ordinary version`() {
        assertEquals("looks Normal", guess(Look(), "Normal", "Foil"))
        assertEquals("looks Holofoil", guess(Look(), "Reverse Holofoil", "Holofoil"))
        assertEquals("looks Normal", guess(shine(Float.NaN, Float.NaN, whole = 0.05f), "Normal", "Reverse Holofoil"))
        assertEquals("looks Unlimited", guess(shine(0.2f, 0.2f), "1st Edition", "Unlimited"))
    }

    @Test fun `without other light to compare, stray colors under the text give foil away`() {
        assertEquals("looks Reverse Holofoil", guess(Look(shimmer = 0.09f), "Normal", "Reverse Holofoil"))
        assertEquals("looks Reverse Holofoil", guess(Look(shimmer = 0.09f), "Normal", "Holofoil", "Reverse Holofoil"))
        assertEquals("looks Holofoil", guess(Look(shimmer = 0.09f), "Normal", "Holofoil"))
        assertEquals("looks Normal", guess(Look(shimmer = 0.05f), "Normal", "Reverse Holofoil"))
        assertEquals("the comparison knows better", "looks Normal", guess(Look(shine = Shine(0.05f, 0.05f, 0.05f, 0.2f), shimmer = 0.09f), "Normal", "Reverse Holofoil"))
        val dazzled = Shine(0.05f, 0.05f, text = Float.NaN, light = 0.2f)
        assertEquals("looks Reverse Holofoil", guess(Look(shine = dazzled, shimmer = 0.09f), "Normal", "Reverse Holofoil"))
    }

    @Test fun `only some cards need a closer look at their shine`() {
        fun open(look: Look, vararg finishes: String) = Finishes.isOpen(prices(*finishes), look)
        assertEquals(true, open(Look(), "Normal", "Foil"))
        assertEquals(true, open(Look(), "Holofoil", "Reverse Holofoil"))
        assertEquals(false, open(Look(), "Foil"))
        assertEquals(false, open(Look(), "1st Edition", "Unlimited"))
        assertEquals(false, open(Look(mark = false), "Normal", "Foil"))
        assertEquals(false, open(shine(0.05f, 0.05f), "Normal", "Foil"))
        assertEquals("stray colors are weaker evidence", true, open(Look(shimmer = 0.09f), "Normal", "Reverse Holofoil"))
    }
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
