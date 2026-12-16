package com.studioyebisu.haasandroid

internal class MicPress(
    private val slop: Float,
    private val cancelDistance: Float,
    density: Float = 1f,
) {
    enum class Action { NONE, DRAG, DOCK, ADD_WORD, HANDS_FREE, START_HOLD, COMMIT, CANCEL, CANCEL_HINT, RECORD_HINT }
    private val circle = MicCircle(density)

    private enum class Phase { UP, PRESSED, DRAGGING, HOLDING, CANCEL_ARMED }
    private var phase = Phase.UP
    val tracking get() = phase != Phase.UP

    fun down() {
        circle.reset()
        phase = Phase.PRESSED
    }

    fun hold(): Action {
        if (phase != Phase.PRESSED) return Action.NONE
        phase = Phase.HOLDING
        return Action.START_HOLD
    }

    fun trackDragSample(dx: Float, dy: Float) {
        if (phase == Phase.PRESSED || phase == Phase.DRAGGING) move(dx, dy)
    }

    fun move(dx: Float, dy: Float): Action {
        if (phase == Phase.UP) return Action.NONE
        if (phase == Phase.PRESSED || phase == Phase.DRAGGING) circle.add(dx, dy)
        if (phase == Phase.DRAGGING) return Action.DRAG
        if (phase == Phase.PRESSED) {
            if (dx * dx + dy * dy <= slop * slop) return Action.NONE
            phase = Phase.DRAGGING
            return Action.DRAG
        }
        if (dy < -cancelDistance && phase != Phase.CANCEL_ARMED) {
            phase = Phase.CANCEL_ARMED
            return Action.CANCEL_HINT
        }
        if (dy >= -cancelDistance && phase == Phase.CANCEL_ARMED) {
            phase = Phase.HOLDING
            return Action.RECORD_HINT
        }
        return Action.NONE
    }

    fun up(elapsed: Long, cancelled: Boolean): Action {
        val prior = phase
        phase = Phase.UP
        return when {
            prior == Phase.UP -> Action.NONE
            prior == Phase.DRAGGING -> if (!cancelled && circle.matches(elapsed)) Action.ADD_WORD else Action.DOCK
            cancelled || prior == Phase.CANCEL_ARMED -> Action.CANCEL
            prior == Phase.HOLDING -> Action.COMMIT
            elapsed < HOLD_MS -> Action.HANDS_FREE
            else -> Action.NONE
        }
    }

    companion object {
        const val HOLD_MS = 350L
    }
}
