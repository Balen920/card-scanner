package cardscanner.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The limits are those of TCGplayer's conditioning standards. */
class WearTest {
    private fun grade(vararg stretches: Float, spots: List<Float> = emptyList()) = Wear(stretches.toList(), spots).condition

    @Test
    fun `an untouched card is near mint`() {
        assertEquals(0, Wear(emptyList(), emptyList()).points)
        assertEquals(Condition.NM, grade())
    }

    @Test
    fun `up to three slight stretches of edge wear are still near mint`() {
        assertEquals(Condition.NM, grade(20f))
        assertEquals(Condition.NM, grade(1f, 5f, 19f))
        assertEquals(Condition.LP, grade(1f, 5f, 19f, 2f))
    }

    @Test
    fun `one longer stretch rules out near mint`() {
        assertEquals(2, Wear(listOf(20.5f), emptyList()).points)
        assertEquals(Condition.LP, grade(20.5f))
        assertEquals(Condition.LP, grade(80f))
        assertEquals(Condition.MP, grade(81f))
        assertEquals(Condition.MP, grade(160f))
        assertEquals(Condition.HP, grade(161f))
    }

    @Test
    fun `points add up`() {
        assertEquals(Condition.LP, grade(30f, 30f, 30f)) // 6
        assertEquals(Condition.MP, grade(30f, 30f, 30f, 5f)) // 7
        assertEquals(Condition.MP, grade(90f, 90f, 90f)) // 12
        assertEquals(Condition.HP, grade(90f, 90f, 90f, 1f)) // 13
    }

    @Test
    fun `wear that reaches further in than half a millimeter weighs more`() {
        assertEquals(Condition.LP, grade(spots = listOf(1f)))
        assertEquals(Condition.LP, grade(spots = listOf(2.5f)))
        assertEquals(Condition.MP, grade(spots = listOf(2.6f)))
        assertEquals(Condition.MP, grade(spots = listOf(10f)))
        assertEquals(Condition.HP, grade(spots = listOf(11f)))
        assertEquals(Condition.HP, grade(spots = listOf(40f)))
        assertEquals(Condition.DMG, grade(spots = listOf(41f)))
        assertEquals(Condition.MP, grade(5f, 5f, 5f, spots = listOf(1f, 1f, 1f, 1f))) // 7 points
    }

    @Test
    fun `more than 24 points is damaged`() {
        assertEquals(Condition.HP, grade(170f, 170f, 170f))
        assertEquals(Condition.DMG, grade(170f, 170f, 170f, 1f))
    }

    private val near = Wear(emptyList(), emptyList())
    private val light = Wear(listOf(30f), emptyList())
    private val heavy = Wear(listOf(170f), emptyList())

    @Test
    fun `wear has to be seen twice, an untouched edge only once`() {
        assertEquals(Condition.NM, Wear.agreed(listOf(near))?.condition)
        assertNull(Wear.agreed(listOf(light)))
        assertNull(Wear.agreed(listOf(Wear(listOf(5f), emptyList()))))
        assertNull(Wear.agreed(emptyList()))
        assertEquals(Condition.NM, Wear.agreed(listOf(near, near))?.condition)
        assertEquals(Condition.HP, Wear.agreed(listOf(heavy, heavy))?.condition)
    }

    @Test
    fun `most pictures have to agree`() {
        assertNull(Wear.agreed(listOf(near, heavy)))
        assertEquals(Condition.NM, Wear.agreed(listOf(near, heavy, near))?.condition)
        assertEquals(Condition.HP, Wear.agreed(listOf(heavy, near, heavy))?.condition)
        assertNull(Wear.agreed(listOf(near, Wear(listOf(100f), emptyList()), Wear(listOf(170f, 170f, 170f, 5f), emptyList()))))
    }

    @Test
    fun `between two neighboring grades it is the better one`() {
        assertEquals(Condition.NM, Wear.agreed(listOf(light, near))?.condition)
        assertEquals(Condition.LP, Wear.agreed(listOf(light, near, light))?.condition)
    }

    @Test
    fun `no answer when most pictures have none`() {
        assertEquals(Condition.NM, Wear.agreed(listOf(near, null, near))?.condition)
        assertNull(Wear.agreed(listOf(null, near, null, null, near)))
        assertNull(Wear.agreed(listOf(null, null)))
    }
}
