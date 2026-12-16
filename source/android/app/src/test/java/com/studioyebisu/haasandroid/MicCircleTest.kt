package com.studioyebisu.haasandroid

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class MicCircleTest {
    private fun traceEllipse(
        circle: MicCircle,
        density: Float,
        diameterXdp: Float,
        diameterYdp: Float = diameterXdp,
        sweepDeg: Float = 360f,
        startDeg: Float = 0f,
        tiltDeg: Float = 0f,
        steps: Int = 48,
        driftXdp: Float = 0f,
        driftYdp: Float = 0f,
        wobbleFraction: Float = 0f,
        wobbleCycles: Float = 5f,
    ) {
        val rx = diameterXdp * 0.5f * density
        val ry = diameterYdp * 0.5f * density
        val startRad = startDeg * DEG
        val sweepRad = sweepDeg * DEG
        val tiltRad = tiltDeg * DEG
        val cosT = cos(tiltRad)
        val sinT = sin(tiltRad)

        val ux0 = rx * cos(startRad)
        val uy0 = ry * sin(startRad)
        val x0 = ux0 * cosT - uy0 * sinT
        val y0 = ux0 * sinT + uy0 * cosT

        for (i in 1..steps) {
            val f = i.toFloat() / steps
            val angle = startRad + sweepRad * f
            val scale = 1f + wobbleFraction * sin(wobbleCycles * 2f * PI.toFloat() * f)
            val ux = rx * scale * cos(angle)
            val uy = ry * scale * sin(angle)
            val x = ux * cosT - uy * sinT - x0 + driftXdp * density * f
            val y = ux * sinT + uy * cosT - y0 + driftYdp * density * f
            circle.add(x, y)
        }
    }

    private fun tracePolyline(circle: MicCircle, density: Float, pointsDp: List<Pair<Float, Float>>, stepsPerSegment: Int = 12) {
        var prevX = 0f
        var prevY = 0f
        for ((tx, ty) in pointsDp) {
            val endX = tx * density
            val endY = ty * density
            for (i in 1..stepsPerSegment) {
                val f = i.toFloat() / stepsPerSegment
                circle.add(prevX + (endX - prevX) * f, prevY + (endY - prevY) * f)
            }
            prevX = endX
            prevY = endY
        }
    }

    @Test fun acceptsClockwiseAndCounterClockwiseCirclesFromAnyStart() {
        val density = 3f
        for (sweep in listOf(360f, -360f)) {
            for (start in listOf(0f, 90f, 180f, 270f, 45f)) {
                val circle = MicCircle(density)
                traceEllipse(circle, density, diameterXdp = 64f, sweepDeg = sweep, startDeg = start)
                assertTrue("sweep=$sweep start=$start should match", circle.matches(650L))
            }
        }
    }

    @Test fun acceptsMinimumDiameterAcrossDensitiesAndFastSampling() {
        for (density in listOf(1f, 2f, 2.75f, 3f, 4f)) {
            val circle = MicCircle(density)
            traceEllipse(circle, density, diameterXdp = 40f, steps = 32)
            assertTrue("40dp circle at density=$density should match", circle.matches(500L))
        }

        val fast = MicCircle(3f)
        traceEllipse(fast, 3f, diameterXdp = 48f, steps = 12)
        assertTrue(fast.matches(240L))

        val large = MicCircle(3f)
        traceEllipse(large, 3f, diameterXdp = 160f, sweepDeg = -360f, steps = 64)
        assertTrue(large.matches(1100L))
    }

    @Test fun acceptsModeratelyEllipticalCirclesIncludingTilted() {
        val density = 3f

        val wide = MicCircle(density)
        traceEllipse(wide, density, diameterXdp = 74f, diameterYdp = 46f)
        assertTrue(wide.matches(700L))

        val tall = MicCircle(density)
        traceEllipse(tall, density, diameterXdp = 46f, diameterYdp = 74f, sweepDeg = -360f)
        assertTrue(tall.matches(700L))

        val tilted = MicCircle(density)
        traceEllipse(tilted, density, diameterXdp = 70f, diameterYdp = 45f, tiltDeg = 40f)
        assertTrue(tilted.matches(800L))
    }

    @Test fun acceptsSlightClosureGapOvershootDriftAndHandWobble() {
        val density = 3f

        val open = MicCircle(density)
        traceEllipse(open, density, diameterXdp = 60f, sweepDeg = 310f)
        assertTrue(open.matches(620L))

        val overshot = MicCircle(density)
        traceEllipse(overshot, density, diameterXdp = 60f, sweepDeg = -415f, steps = 56)
        assertTrue(overshot.matches(880L))

        val drifted = MicCircle(density)
        traceEllipse(drifted, density, diameterXdp = 64f, driftXdp = 14f, driftYdp = 6f)
        assertTrue(drifted.matches(750L))

        val wobbly = MicCircle(density)
        traceEllipse(wobbly, density, diameterXdp = 60f, wobbleFraction = 0.08f, wobbleCycles = 5f)
        assertTrue(wobbly.matches(820L))
    }

    @Test fun enforcesElapsedTimeLimit() {
        val density = 2f
        val circle = MicCircle(density)
        traceEllipse(circle, density, diameterXdp = 56f)

        assertTrue(circle.matches(0L))
        assertTrue(circle.matches(900L))
        assertTrue(circle.matches(MicCircle.MAX_ELAPSED_MS))
        assertFalse(circle.matches(-1L))
        assertFalse(circle.matches(MicCircle.MAX_ELAPSED_MS + 1L))
        assertFalse(circle.matches(5000L))
    }

    @Test fun rejectsStraightLinesAndBackAndForthStrokes() {
        val density = 3f

        val straight = MicCircle(density)
        tracePolyline(straight, density, listOf(80f to 0f))
        assertFalse(straight.matches(400L))

        val backAndForth = MicCircle(density)
        tracePolyline(backAndForth, density, listOf(80f to 0f, 0f to 0f))
        assertFalse(backAndForth.matches(500L))

        val diagonalBackAndForth = MicCircle(density)
        tracePolyline(diagonalBackAndForth, density, listOf(60f to 60f, 56f to 64f, 0f to 0f))
        assertFalse(diagonalBackAndForth.matches(550L))

        val narrowLoop = MicCircle(density)
        traceEllipse(narrowLoop, density, diameterXdp = 96f, diameterYdp = 24f, tiltDeg = 30f)
        assertFalse(narrowLoop.matches(600L))
    }

    @Test fun rejectsUShapesAndOpenArcs() {
        val density = 3f

        val standardU = MicCircle(density)
        tracePolyline(standardU, density, listOf(0f to 42f, 12f to 58f, 30f to 62f, 48f to 58f, 60f to 42f, 60f to 0f))
        assertFalse(standardU.matches(650L))

        val tallNarrowU = MicCircle(density)
        tracePolyline(tallNarrowU, density, listOf(0f to 58f, 8f to 70f, 20f to 74f, 32f to 70f, 40f to 58f, 40f to 0f))
        assertFalse(tallNarrowU.matches(700L))

        val wideU = MicCircle(density)
        tracePolyline(wideU, density, listOf(0f to 36f, 20f to 46f, 60f to 46f, 80f to 36f, 80f to 0f))
        assertFalse(wideU.matches(650L))

        val semicircle = MicCircle(density)
        traceEllipse(semicircle, density, diameterXdp = 64f, sweepDeg = 180f, steps = 28)
        assertFalse(semicircle.matches(500L))

        val threeQuarterOpen = MicCircle(density)
        traceEllipse(threeQuarterOpen, density, diameterXdp = 64f, sweepDeg = -240f, steps = 36)
        assertFalse(threeQuarterOpen.matches(600L))
    }

    @Test fun rejectsSmallCirclesAndMicroJitter() {
        val density = 3f

        for (diameter in listOf(10f, 20f, 30f)) {
            val small = MicCircle(density)
            traceEllipse(small, density, diameterXdp = diameter)
            assertFalse("diameter=$diameter should be rejected", small.matches(500L))
        }

        val jitter = MicCircle(density)
        for (i in 1..200) {
            val angle = i * 0.7f
            jitter.add(cos(angle) * 4f * density, sin(angle * 1.3f) * 4f * density)
        }
        assertFalse(jitter.matches(600L))

        val empty = MicCircle(density)
        assertFalse(empty.matches(300L))
    }

    @Test fun rejectsChaoticFigureEightZigzagAndMultiTurn() {
        val density = 3f

        val figureEight = MicCircle(density)
        val steps = 80
        val amp = 32f * density
        for (i in 1..steps) {
            val t = 2f * PI.toFloat() * i / steps
            figureEight.add(amp * sin(t), amp * sin(2f * t))
        }
        assertFalse(figureEight.matches(900L))

        val scribble = MicCircle(density)
        tracePolyline(
            scribble,
            density,
            listOf(
                55f to 10f,
                -15f to 45f,
                60f to 65f,
                10f to -10f,
                45f to 35f,
                -20f to 55f,
                30f to 15f,
                0f to 0f,
            ),
            stepsPerSegment = 8,
        )
        assertFalse(scribble.matches(1000L))

        val jagged = MicCircle(density)
        traceEllipse(jagged, density, diameterXdp = 64f, steps = 96, wobbleFraction = 0.45f, wobbleCycles = 12f)
        assertFalse(jagged.matches(950L))

        val doubleLoop = MicCircle(density)
        traceEllipse(doubleLoop, density, diameterXdp = 60f, sweepDeg = 720f, steps = 96)
        assertFalse(doubleLoop.matches(1200L))
    }

    @Test fun handlesHighPointCountWithinBoundedMemory() {
        val density = 3f

        val denseCircle = MicCircle(density)
        traceEllipse(denseCircle, density, diameterXdp = 64f, steps = 10_000)
        assertTrue(denseCircle.matches(900L))

        val hugeCircle = MicCircle(density)
        traceEllipse(hugeCircle, density, diameterXdp = 500f, steps = 2_000)
        assertTrue(hugeCircle.matches(1500L))

        val chaoticFlood = MicCircle(density)
        for (i in 1..10_000) {
            val x = ((i * 37) % 80 - 40) * density
            val y = ((i * 53) % 80 - 40) * density
            chaoticFlood.add(x, y)
        }
        assertFalse(chaoticFlood.matches(1000L))
    }

    @Test fun resetsCleanlyAndGuardsInvalidInputs() {
        val density = 3f
        val circle = MicCircle(density)

        for (i in 1..2_000) {
            val x = ((i * 29) % 100 - 50) * density
            val y = ((i * 41) % 100 - 50) * density
            circle.add(x, y)
        }
        assertFalse(circle.matches(900L))

        circle.reset()
        assertFalse(circle.matches(300L))

        circle.add(Float.NaN, 10f)
        circle.add(Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)
        traceEllipse(circle, density, diameterXdp = 56f, sweepDeg = -360f)
        assertTrue(circle.matches(700L))
        assertTrue(circle.matches(700L))

        circle.reset()
        assertFalse(circle.matches(700L))

        val zeroDensity = MicCircle(0f)
        traceEllipse(zeroDensity, 1f, diameterXdp = 60f)
        assertFalse(zeroDensity.matches(500L))

        val nanDensity = MicCircle(Float.NaN)
        traceEllipse(nanDensity, 1f, diameterXdp = 60f)
        assertFalse(nanDensity.matches(500L))
    }

    companion object {
        private const val DEG = 0.017453292f
    }
}
