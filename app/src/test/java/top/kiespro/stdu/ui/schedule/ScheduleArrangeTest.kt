package top.kiespro.stdu.ui.schedule

import org.junit.Assert.assertEquals
import org.junit.Test

class ScheduleArrangeTest {

    private fun stateWith(vararg slots: ArrangeSlot): ArrangeState = ArrangeState(
        courses = emptyList(),
        termWeeks = 16,
        prefillSlots = slots.toList(),
    )

    @Test
    fun bottomDragTracksFingerWithoutExplodingOrDrifting() {
        val state = stateWith(ArrangeSlot(day = 2, start = 3, end = 5))

        state.onGesture(GridGesture.Down(day = 2, period = 5, index = 0, mode = ArrangeDragMode.BOTTOM))
        // Repeated drag events inside the starting cell must not grow end period
        repeat(5) {
            state.onGesture(GridGesture.Drag(day = 2, period = 5))
            assertEquals(ArrangeSlot(2, 3, 5), state.active)
        }

        // Stretch down, clamp at 13, then shrink back and clamp at baseStart
        state.onGesture(GridGesture.Drag(day = 2, period = 7))
        assertEquals(ArrangeSlot(2, 3, 7), state.active)
        state.onGesture(GridGesture.Drag(day = 2, period = 7))
        assertEquals(ArrangeSlot(2, 3, 7), state.active)
        state.onGesture(GridGesture.Drag(day = 5, period = 15))
        assertEquals(ArrangeSlot(2, 3, 13), state.active)
        state.onGesture(GridGesture.Drag(day = 2, period = 1))
        assertEquals(ArrangeSlot(2, 3, 3), state.active)
        state.onGesture(GridGesture.Drag(day = 2, period = 6))
        assertEquals(ArrangeSlot(2, 3, 6), state.active)
        state.onGesture(GridGesture.Up)
        assertEquals(ArrangeSlot(2, 3, 6), state.active)
    }

    @Test
    fun topDragStaysAnchoredAcrossClampsAndReversals() {
        val state = stateWith(ArrangeSlot(day = 4, start = 4, end = 6))

        state.onGesture(GridGesture.Down(day = 4, period = 4, index = 0, mode = ArrangeDragMode.TOP))
        state.onGesture(GridGesture.Drag(day = 4, period = 4))
        assertEquals(ArrangeSlot(4, 4, 6), state.active)

        // Stretch upward past period 1, then drag back down past baseEnd, then back to 3
        state.onGesture(GridGesture.Drag(day = 4, period = 0))
        assertEquals(ArrangeSlot(4, 1, 6), state.active)
        state.onGesture(GridGesture.Drag(day = 4, period = 2))
        assertEquals(ArrangeSlot(4, 2, 6), state.active)
        state.onGesture(GridGesture.Drag(day = 4, period = 9))
        assertEquals(ArrangeSlot(4, 6, 6), state.active)
        state.onGesture(GridGesture.Drag(day = 1, period = 3))
        assertEquals(ArrangeSlot(4, 3, 6), state.active)
        state.onGesture(GridGesture.Up)
        assertEquals(ArrangeSlot(4, 3, 6), state.active)
    }

    @Test
    fun moveAndNewDragPreserveDurationAndBounds() {
        val state = stateWith(ArrangeSlot(day = 2, start = 3, end = 5), ArrangeSlot(day = 5, start = 1, end = 2))

        // MOVE preserves 3-period duration and only modifies the hit slot
        state.onGesture(GridGesture.Down(day = 2, period = 4, index = 0, mode = ArrangeDragMode.MOVE))
        state.onGesture(GridGesture.Drag(day = 4, period = 6))
        assertEquals(ArrangeSlot(4, 5, 7), state.slots[0])
        assertEquals(ArrangeSlot(5, 1, 2), state.slots[1])
        state.onGesture(GridGesture.Drag(day = 7, period = 13))
        assertEquals(ArrangeSlot(7, 11, 13), state.slots[0])
        state.onGesture(GridGesture.Drag(day = 1, period = 1))
        assertEquals(ArrangeSlot(1, 1, 3), state.slots[0])
        state.onGesture(GridGesture.Up)

        // NEW supports dragging downward and upward from anchor
        state.onGesture(GridGesture.Down(day = 3, period = 6, index = null, mode = ArrangeDragMode.NEW))
        assertEquals(ArrangeSlot(3, 6, 7), state.active)
        state.onGesture(GridGesture.Drag(day = 3, period = 9))
        assertEquals(ArrangeSlot(3, 6, 9), state.active)
        state.onGesture(GridGesture.Drag(day = 3, period = 4))
        assertEquals(ArrangeSlot(3, 4, 6), state.active)
        state.onGesture(GridGesture.Up)
        assertEquals(ArrangeSlot(3, 4, 6), state.active)
    }
}
