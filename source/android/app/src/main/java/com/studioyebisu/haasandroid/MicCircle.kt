package com.studioyebisu.haasandroid

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

internal class MicCircle(private val density: Float) {
    private val xs = FloatArray(MAX_POINTS)
    private val ys = FloatArray(MAX_POINTS)
    private val baseStepPx = if (density.isFinite() && density > 0f) maxOf(1f, density * MIN_STEP_DP) else 1f
    private var count = 1
    private var lastX = 0f
    private var lastY = 0f
    private var rawX = 0f
    private var rawY = 0f
    private var rawPathLength = 0.0
    private var stepPx = baseStepPx

    init {
        reset()
    }

    fun reset() {
        xs[0] = 0f
        ys[0] = 0f
        count = 1
        lastX = 0f
        lastY = 0f
        rawX = 0f
        rawY = 0f
        rawPathLength = 0.0
        stepPx = baseStepPx
    }

    fun add(dx: Float, dy: Float) {
        if (!dx.isFinite() || !dy.isFinite()) return
        lastX = dx
        lastY = dy

        val rawDist = hypot(dx - rawX, dy - rawY)
        if (rawDist >= baseStepPx) {
            if (rawPathLength.isFinite()) rawPathLength += rawDist.toDouble()
            rawX = dx
            rawY = dy
        }

        val dist = hypot(dx - xs[count - 1], dy - ys[count - 1])
        if (dist < stepPx) return
        if (count == MAX_POINTS) compact()
        xs[count] = dx
        ys[count] = dy
        count++
    }

    fun matches(elapsedMs: Long): Boolean {
        if (!density.isFinite() || density <= 0f) return false
        if (elapsedMs < 0L || elapsedMs > MAX_ELAPSED_MS) return false

        val hasTail = hypot(lastX - xs[count - 1], lastY - ys[count - 1]) > TAIL_EPSILON_PX
        val pointCount = if (hasTail) count + 1 else count
        if (pointCount < MIN_POINTS) return false

        val rx = FloatArray(SAMPLE_COUNT)
        val ry = FloatArray(SAMPLE_COUNT)
        val polyLength = resample(pointCount, rx, ry)
        if (polyLength <= 0f || !polyLength.isFinite()) return false

        var mx = 0f
        var my = 0f
        for (i in 0 until SAMPLE_COUNT) {
            mx += rx[i]
            my += ry[i]
        }
        mx /= SAMPLE_COUNT
        my /= SAMPLE_COUNT

        var cxx = 0f
        var cyy = 0f
        var cxy = 0f
        for (i in 0 until SAMPLE_COUNT) {
            val dx = rx[i] - mx
            val dy = ry[i] - my
            cxx += dx * dx
            cyy += dy * dy
            cxy += dx * dy
        }
        val axisAngle = 0.5f * atan2(2f * cxy, cxx - cyy)
        val cosA = cos(axisAngle)
        val sinA = sin(axisAngle)

        var minU = Float.POSITIVE_INFINITY
        var maxU = Float.NEGATIVE_INFINITY
        var minV = Float.POSITIVE_INFINITY
        var maxV = Float.NEGATIVE_INFINITY
        for (i in 0 until SAMPLE_COUNT) {
            val dx = rx[i] - mx
            val dy = ry[i] - my
            val u = dx * cosA + dy * sinA
            val v = -dx * sinA + dy * cosA
            if (u < minU) minU = u
            if (u > maxU) maxU = u
            if (v < minV) minV = v
            if (v > maxV) maxV = v
        }

        val spanU = maxU - minU
        val spanV = maxV - minV
        val majorSpan = maxOf(spanU, spanV)
        val minorSpan = minOf(spanU, spanV)
        if (minorSpan <= 0f) return false

        val minorDp = minorSpan / density
        val meanSpan = (majorSpan + minorSpan) * 0.5f
        val meanDp = meanSpan / density
        if (minorDp < MIN_MINOR_DIAMETER_DP || meanDp < MIN_MEAN_DIAMETER_DP) return false
        if (majorSpan / minorSpan > MAX_ASPECT_RATIO) return false

        val centerU = (minU + maxU) * 0.5f
        val centerV = (minV + maxV) * 0.5f
        val ru = spanU * 0.5f
        val rv = spanV * 0.5f

        val nu = FloatArray(SAMPLE_COUNT)
        val nv = FloatArray(SAMPLE_COUNT)
        val radii = FloatArray(SAMPLE_COUNT)
        var sumR = 0f
        var insideCount = 0
        var sectorMask = 0
        var netSweep = 0f
        var absSweep = 0f
        var prevTheta = 0f

        for (i in 0 until SAMPLE_COUNT) {
            val dx = rx[i] - mx
            val dy = ry[i] - my
            val u = (dx * cosA + dy * sinA - centerU) / ru
            val v = (-dx * sinA + dy * cosA - centerV) / rv
            nu[i] = u
            nv[i] = v

            val r = hypot(u, v)
            radii[i] = r
            sumR += r
            if (r < INNER_RADIUS_LIMIT) insideCount++

            val theta = atan2(v, u)
            val sector = (((theta + PI_F) / TWO_PI_F) * SECTOR_COUNT).toInt().coerceIn(0, SECTOR_COUNT - 1)
            sectorMask = sectorMask or (1 shl sector)
            if (i > 0) {
                val delta = wrapPi(theta - prevTheta)
                netSweep += delta
                absSweep += abs(delta)
            }
            prevTheta = theta
        }

        val meanR = sumR / SAMPLE_COUNT
        if (meanR < MIN_MEAN_RADIUS || insideCount > MAX_INSIDE_SAMPLES) return false
        if (sectorMask.countOneBits() < MIN_SECTORS) return false

        var varR = 0f
        for (i in 0 until SAMPLE_COUNT) {
            val diff = radii[i] - meanR
            varR += diff * diff
        }
        val cvR = sqrt(varR / SAMPLE_COUNT) / meanR
        if (cvR > MAX_RADIAL_CV) return false

        val absNetSweep = abs(netSweep)
        if (absNetSweep < MIN_SWEEP_RAD || absNetSweep > MAX_SWEEP_RAD) return false
        if (absSweep <= 0f || absNetSweep / absSweep < MIN_MONOTONICITY) return false

        // Coarse chord turns separate a closed/nearly-closed loop from a tall U-shape whose legs only turn 180 deg.
        var netTurn = 0f
        var absTurn = 0f
        var hasPrevDir = false
        var prevDir = 0f
        var i = TURN_STRIDE
        while (i < SAMPLE_COUNT) {
            val du = nu[i] - nu[i - TURN_STRIDE]
            val dv = nv[i] - nv[i - TURN_STRIDE]
            if (du * du + dv * dv > 1e-6f) {
                val dir = atan2(dv, du)
                if (hasPrevDir) {
                    val delta = wrapPi(dir - prevDir)
                    netTurn += delta
                    absTurn += abs(delta)
                }
                prevDir = dir
                hasPrevDir = true
            }
            i += TURN_STRIDE
        }
        if (netTurn * netSweep <= 0f) return false
        val absNetTurn = abs(netTurn)
        if (absNetTurn < MIN_TURN_RAD || absNetTurn > MAX_TURN_RAD) return false
        if (absTurn / absNetTurn > MAX_TURN_WIGGLE) return false

        val perimeter = ellipsePerimeter(ru, rv)
        val totalPath = maxOf(rawPathLength.toFloat(), polyLength)
        if (!totalPath.isFinite()) return false
        if (totalPath < perimeter * MIN_PATH_PERIMETER_RATIO || totalPath > perimeter * MAX_PATH_PERIMETER_RATIO) {
            return false
        }

        val expectedArc = perimeter * (absNetSweep / TWO_PI_F)
        if (totalPath < expectedArc * MIN_ARC_LENGTH_RATIO || totalPath > expectedArc * MAX_ARC_LENGTH_RATIO) {
            return false
        }

        val endDist = hypot(lastX, lastY)
        return endDist <= meanSpan * MAX_CLOSURE_RATIO
    }

    private fun compact() {
        var write = 1
        var read = 2
        while (read < count - 1) {
            xs[write] = xs[read]
            ys[write] = ys[read]
            write++
            read += 2
        }
        xs[write] = xs[count - 1]
        ys[write] = ys[count - 1]
        count = write + 1
        stepPx = minOf(stepPx * 2f, MAX_STEP_PX)
    }

    private fun pointX(index: Int): Float = if (index < count) xs[index] else lastX

    private fun pointY(index: Int): Float = if (index < count) ys[index] else lastY

    private fun resample(pointCount: Int, outX: FloatArray, outY: FloatArray): Float {
        var polyLength = 0f
        for (i in 1 until pointCount) {
            polyLength += hypot(pointX(i) - pointX(i - 1), pointY(i) - pointY(i - 1))
        }
        if (polyLength <= 0f || !polyLength.isFinite()) return 0f

        outX[0] = pointX(0)
        outY[0] = pointY(0)
        val step = polyLength / (SAMPLE_COUNT - 1)
        var segStartDist = 0f
        var sampleIdx = 1
        var target = step

        for (i in 1 until pointCount) {
            val x0 = pointX(i - 1)
            val y0 = pointY(i - 1)
            val x1 = pointX(i)
            val y1 = pointY(i)
            val segLen = hypot(x1 - x0, y1 - y0)
            if (segLen <= 0f) continue
            val segEndDist = segStartDist + segLen
            while (sampleIdx < SAMPLE_COUNT - 1 && target <= segEndDist) {
                val t = ((target - segStartDist) / segLen).coerceIn(0f, 1f)
                outX[sampleIdx] = x0 + (x1 - x0) * t
                outY[sampleIdx] = y0 + (y1 - y0) * t
                sampleIdx++
                target = sampleIdx * step
            }
            segStartDist = segEndDist
        }

        val endX = pointX(pointCount - 1)
        val endY = pointY(pointCount - 1)
        while (sampleIdx < SAMPLE_COUNT) {
            outX[sampleIdx] = endX
            outY[sampleIdx] = endY
            sampleIdx++
        }
        return polyLength
    }

    private fun wrapPi(angle: Float): Float {
        var a = angle
        while (a > PI_F) a -= TWO_PI_F
        while (a <= -PI_F) a += TWO_PI_F
        return a
    }

    private fun ellipsePerimeter(ru: Float, rv: Float): Float {
        val h = sqrt((3f * ru + rv) * (ru + 3f * rv))
        return PI_F * (3f * (ru + rv) - h)
    }

    companion object {
        const val MAX_ELAPSED_MS = 2200L

        private const val MAX_POINTS = 256
        private const val MIN_POINTS = 8
        private const val SAMPLE_COUNT = 33
        private const val TURN_STRIDE = 2
        private const val SECTOR_COUNT = 8
        private const val MIN_SECTORS = 7
        private const val MIN_STEP_DP = 2f
        private const val MAX_STEP_PX = 1_000_000f
        private const val TAIL_EPSILON_PX = 1e-3f

        private const val MIN_MEAN_DIAMETER_DP = 36f
        private const val MIN_MINOR_DIAMETER_DP = 26f
        private const val MAX_ASPECT_RATIO = 1.95f

        private const val MIN_MEAN_RADIUS = 0.72f
        private const val MAX_RADIAL_CV = 0.30f
        private const val INNER_RADIUS_LIMIT = 0.45f
        private const val MAX_INSIDE_SAMPLES = 3

        private const val PI_F = 3.1415927f
        private const val TWO_PI_F = 6.2831855f
        private const val DEG_TO_RAD = 0.017453292f

        private const val MIN_SWEEP_RAD = 285f * DEG_TO_RAD
        private const val MAX_SWEEP_RAD = 470f * DEG_TO_RAD
        private const val MIN_MONOTONICITY = 0.80f

        private const val MIN_TURN_RAD = 245f * DEG_TO_RAD
        private const val MAX_TURN_RAD = 470f * DEG_TO_RAD
        private const val MAX_TURN_WIGGLE = 1.75f

        private const val MIN_PATH_PERIMETER_RATIO = 0.72f
        private const val MAX_PATH_PERIMETER_RATIO = 1.65f
        private const val MIN_ARC_LENGTH_RATIO = 0.75f
        private const val MAX_ARC_LENGTH_RATIO = 1.45f
        private const val MAX_CLOSURE_RATIO = 0.65f
    }
}
