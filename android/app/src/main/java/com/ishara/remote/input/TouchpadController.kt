package com.ishara.remote.input

import kotlin.math.hypot

/**
 * Converts touch down/move/up events into integer mouse deltas (with sub-pixel
 * remainder tracking) and tap-to-click gestures.
 */
class TouchpadController(
    private val sensitivity: Float = 1.5f,
    private val tapMaxDurationMs: Long = 200L,
    private val tapMaxTravelPx: Float = 12f,
    private val onMove: (dx: Int, dy: Int) -> Unit,
    private val onTapClick: () -> Unit
) {
    enum class Action { DOWN, MOVE, UP, CANCEL }

    private var downX = 0f
    private var downY = 0f
    private var downTimeMs = 0L
    private var lastX = 0f
    private var lastY = 0f
    private var remX = 0f
    private var remY = 0f
    private var maxTravelPx = 0f

    fun onTouch(action: Action, x: Float, y: Float, eventTimeMs: Long) {
        when (action) {
            Action.DOWN -> {
                downX = x
                downY = y
                lastX = x
                lastY = y
                downTimeMs = eventTimeMs
                remX = 0f
                remY = 0f
                maxTravelPx = 0f
            }

            Action.MOVE -> {
                val rawDx = (x - lastX) * sensitivity + remX
                val rawDy = (y - lastY) * sensitivity + remY
                lastX = x
                lastY = y

                val travel = hypot(x - downX, y - downY)
                if (travel > maxTravelPx) {
                    maxTravelPx = travel
                }

                val intDx = rawDx.toInt()
                val intDy = rawDy.toInt()
                remX = rawDx - intDx
                remY = rawDy - intDy

                if (intDx != 0 || intDy != 0) {
                    onMove(intDx, intDy)
                }
            }

            Action.UP -> {
                val duration = eventTimeMs - downTimeMs
                if (duration in 0..tapMaxDurationMs && maxTravelPx <= tapMaxTravelPx) {
                    onTapClick()
                }
                remX = 0f
                remY = 0f
            }

            Action.CANCEL -> {
                remX = 0f
                remY = 0f
            }
        }
    }
}
