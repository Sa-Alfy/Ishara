package com.ishara.remote

import com.ishara.remote.input.TouchpadController
import org.junit.Assert.assertEquals
import org.junit.Test

class TouchpadControllerTest {

    @Test
    fun tapWithinThreshold_triggersClickWithoutMove() {
        val moves = mutableListOf<Pair<Int, Int>>()
        var clicks = 0

        val controller = TouchpadController(
            onMove = { dx, dy -> moves.add(dx to dy) },
            onTapClick = { clicks++ }
        )

        controller.onTouch(TouchpadController.Action.DOWN, 100f, 100f, 1000L)
        controller.onTouch(TouchpadController.Action.MOVE, 102f, 101f, 1050L)
        controller.onTouch(TouchpadController.Action.UP, 102f, 101f, 1100L)

        assertEquals(1, clicks)
    }

    @Test
    fun dragBeyondThreshold_emitsMovesAndDoesNotTapClick() {
        val moves = mutableListOf<Pair<Int, Int>>()
        var clicks = 0

        val controller = TouchpadController(
            sensitivity = 1.0f,
            onMove = { dx, dy -> moves.add(dx to dy) },
            onTapClick = { clicks++ }
        )

        controller.onTouch(TouchpadController.Action.DOWN, 100f, 100f, 1000L)
        controller.onTouch(TouchpadController.Action.MOVE, 125f, 110f, 1050L)
        controller.onTouch(TouchpadController.Action.UP, 125f, 110f, 1100L)

        assertEquals(listOf(25 to 10), moves)
        assertEquals(0, clicks)
    }
}
