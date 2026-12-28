package com.anigui.app.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerGestureControllerTest {

    @Test
    fun classifyHorizontalZoneDividesInto30_40_30() {
        val width = 1000f
        assertEquals(PlayerTouchZone.LEFT, classifyHorizontalZone(0f, width))
        assertEquals(PlayerTouchZone.LEFT, classifyHorizontalZone(299.9f, width))
        assertEquals(PlayerTouchZone.CENTER, classifyHorizontalZone(300f, width))
        assertEquals(PlayerTouchZone.CENTER, classifyHorizontalZone(500f, width))
        assertEquals(PlayerTouchZone.CENTER, classifyHorizontalZone(700f, width))
        assertEquals(PlayerTouchZone.RIGHT, classifyHorizontalZone(700.1f, width))
        assertEquals(PlayerTouchZone.RIGHT, classifyHorizontalZone(1000f, width))
        assertEquals(PlayerTouchZone.CENTER, classifyHorizontalZone(100f, 0f))
        assertEquals(PlayerTouchZone.CENTER, classifyHorizontalZone(100f, -50f))
    }

    @Test
    fun holdArbitrationWithActiveSkipPrompt() {
        val sm = PlayerGestureStateMachine()

        // Left zone -> HOLD_SKIP only
        sm.onPrimaryDown(1L, 120f, 200f, 1000f, canControlPlayback = true, isLockedOrSheetOpen = false, hasActiveSkipPrompt = true)
        assertEquals(ScheduledHoldKind.HOLD_SKIP, sm.scheduledHoldKind())
        assertFalse(sm.tryActivateHold2x())
        assertTrue(sm.tryActivateHoldSkip())
        assertEquals(ActiveGestureMode.HOLD_SKIP, sm.mode)
        sm.resetAllPointersUp()

        // Right zone -> HOLD_SKIP only
        sm.onPrimaryDown(2L, 880f, 200f, 1000f, canControlPlayback = true, isLockedOrSheetOpen = false, hasActiveSkipPrompt = true)
        assertEquals(ScheduledHoldKind.HOLD_SKIP, sm.scheduledHoldKind())
        assertFalse(sm.tryActivateHold2x())
        assertTrue(sm.tryActivateHoldSkip())
        assertEquals(ActiveGestureMode.HOLD_SKIP, sm.mode)
        sm.resetAllPointersUp()

        // Center zone -> SPEED_2X only
        sm.onPrimaryDown(3L, 500f, 200f, 1000f, canControlPlayback = true, isLockedOrSheetOpen = false, hasActiveSkipPrompt = true)
        assertEquals(ScheduledHoldKind.SPEED_2X, sm.scheduledHoldKind())
        assertFalse(sm.tryActivateHoldSkip())
        assertTrue(sm.tryActivateHold2x())
        assertEquals(ActiveGestureMode.SPEED_2X, sm.mode)
    }

    @Test
    fun holdArbitrationWithoutSkipPromptAllows2xEverywhere() {
        val sm = PlayerGestureStateMachine()
        listOf(100f, 500f, 900f).forEachIndexed { idx, x ->
            sm.onPrimaryDown(idx.toLong(), x, 200f, 1000f, canControlPlayback = true, isLockedOrSheetOpen = false, hasActiveSkipPrompt = false)
            assertEquals(ScheduledHoldKind.SPEED_2X, sm.scheduledHoldKind())
            assertFalse(sm.tryActivateHoldSkip())
            assertTrue(sm.tryActivateHold2x())
            assertEquals(ActiveGestureMode.SPEED_2X, sm.mode)
            sm.resetAllPointersUp()
        }
    }

    @Test
    fun speed2xAndHoldSkipStrictlyLockOutAllDrags() {
        val sm = PlayerGestureStateMachine()

        // Lock during SPEED_2X
        sm.onPrimaryDown(1L, 500f, 200f, 1000f, canControlPlayback = true, isLockedOrSheetOpen = false, hasActiveSkipPrompt = true)
        assertTrue(sm.tryActivateHold2x())
        assertEquals(ActiveGestureMode.IDLE, sm.tryStartDrag(1L, 0f, -200f, 16f))
        assertEquals(ActiveGestureMode.IDLE, sm.tryStartDrag(1L, 250f, 0f, 16f))
        assertEquals(ActiveGestureMode.IDLE, sm.tryStartDrag(2L, 0f, -200f, 16f))
        assertEquals(ActiveGestureMode.SPEED_2X, sm.mode)
        assertFalse(sm.wasPureTapCandidate())
        sm.resetAllPointersUp()

        // Lock during HOLD_SKIP
        sm.onPrimaryDown(1L, 100f, 200f, 1000f, canControlPlayback = true, isLockedOrSheetOpen = false, hasActiveSkipPrompt = true)
        assertTrue(sm.tryActivateHoldSkip())
        assertEquals(ActiveGestureMode.IDLE, sm.tryStartDrag(1L, 0f, -200f, 16f))
        assertEquals(ActiveGestureMode.IDLE, sm.tryStartDrag(2L, 0f, 200f, 16f))
        assertEquals(ActiveGestureMode.HOLD_SKIP, sm.mode)
        assertFalse(sm.wasPureTapCandidate())
    }

    @Test
    fun dragLockBlocksHold2xAndHoldSkip() {
        val sm = PlayerGestureStateMachine()

        // Volume drag on physical right side blocks holds
        sm.onPrimaryDown(1L, 800f, 300f, 1000f, canControlPlayback = true, isLockedOrSheetOpen = false, hasActiveSkipPrompt = true)
        assertEquals(ActiveGestureMode.IDLE, sm.tryStartDrag(1L, 0f, -10f, 16f)) // below slop
        assertEquals(ActiveGestureMode.VOLUME_DRAG, sm.tryStartDrag(1L, 0f, -20f, 16f))
        assertEquals(ScheduledHoldKind.NONE, sm.scheduledHoldKind())
        assertFalse(sm.tryActivateHold2x())
        assertFalse(sm.tryActivateHoldSkip())
        assertFalse(sm.wasPureTapCandidate())
        sm.resetAllPointersUp()

        // Brightness drag on physical left side blocks holds
        sm.onPrimaryDown(1L, 200f, 300f, 1000f, canControlPlayback = true, isLockedOrSheetOpen = false, hasActiveSkipPrompt = true)
        assertEquals(ActiveGestureMode.BRIGHTNESS_DRAG, sm.tryStartDrag(1L, 0f, 30f, 16f))
        assertEquals(ScheduledHoldKind.NONE, sm.scheduledHoldKind())
        assertFalse(sm.tryActivateHold2x())
        assertFalse(sm.tryActivateHoldSkip())
        assertFalse(sm.wasPureTapCandidate())
        sm.resetAllPointersUp()

        // Seek drag blocks holds
        sm.onPrimaryDown(1L, 500f, 300f, 1000f, canControlPlayback = true, isLockedOrSheetOpen = false, hasActiveSkipPrompt = false)
        assertEquals(ActiveGestureMode.SEEK_DRAG, sm.tryStartDrag(1L, 40f, 0f, 16f))
        assertEquals(ScheduledHoldKind.NONE, sm.scheduledHoldKind())
        assertFalse(sm.tryActivateHold2x())
        assertFalse(sm.tryActivateHoldSkip())
        assertFalse(sm.wasPureTapCandidate())
    }

    @Test
    fun secondaryPointerRejectedAndPrimaryUpKeepsLockUntilFullReset() {
        val sm = PlayerGestureStateMachine()
        sm.onPrimaryDown(10L, 500f, 300f, 1000f, canControlPlayback = true, isLockedOrSheetOpen = false, hasActiveSkipPrompt = false)
        assertTrue(sm.shouldProcessPointerMove(10L))
        assertFalse(sm.shouldProcessPointerMove(11L))
        assertEquals(ActiveGestureMode.IDLE, sm.tryStartDrag(11L, 0f, -100f, 16f))

        assertTrue(sm.tryActivateHold2x())
        sm.onPrimaryUp()
        assertTrue(sm.isPrimaryReleased)
        assertFalse(sm.shouldProcessPointerMove(10L))
        assertFalse(sm.shouldProcessPointerMove(11L))
        assertEquals(ActiveGestureMode.IDLE, sm.tryStartDrag(10L, 0f, -100f, 16f))
        assertEquals(ActiveGestureMode.IDLE, sm.tryStartDrag(11L, 0f, -100f, 16f))
        assertFalse(sm.tryActivateHold2x())
        assertFalse(sm.tryActivateHoldSkip())

        // Only after all pointers are released does reset unlock the state machine
        sm.resetAllPointersUp()
        assertEquals(ActiveGestureMode.IDLE, sm.mode)
        assertFalse(sm.isPrimaryReleased)
        assertNull(sm.activePointerId)
    }

    @Test
    fun oppositeSideHudMappingMatchesPhysicalSides() {
        assertEquals(PhysicalHudSide.LEFT, hudSideForGesture(ActiveGestureMode.VOLUME_DRAG))
        assertEquals(PhysicalHudSide.RIGHT, hudSideForGesture(ActiveGestureMode.BRIGHTNESS_DRAG))
        assertNull(hudSideForGesture(ActiveGestureMode.SEEK_DRAG))
        assertNull(hudSideForGesture(ActiveGestureMode.SPEED_2X))
        assertNull(hudSideForGesture(ActiveGestureMode.HOLD_SKIP))
        assertNull(hudSideForGesture(ActiveGestureMode.IDLE))
    }

    @Test
    fun watchPartyGuestCanAdjustVolumeAndBrightnessButCannotSeekOrHold() {
        val sm = PlayerGestureStateMachine()

        // Guest right side vertical drag -> VOLUME_DRAG allowed
        sm.onPrimaryDown(1L, 800f, 300f, 1000f, canControlPlayback = false, isLockedOrSheetOpen = false, hasActiveSkipPrompt = true)
        assertEquals(ScheduledHoldKind.NONE, sm.scheduledHoldKind())
        assertFalse(sm.tryActivateHold2x())
        assertFalse(sm.tryActivateHoldSkip())
        assertEquals(ActiveGestureMode.VOLUME_DRAG, sm.tryStartDrag(1L, 0f, -30f, 16f))
        sm.resetAllPointersUp()

        // Guest left side vertical drag -> BRIGHTNESS_DRAG allowed
        sm.onPrimaryDown(1L, 200f, 300f, 1000f, canControlPlayback = false, isLockedOrSheetOpen = false, hasActiveSkipPrompt = true)
        assertEquals(ActiveGestureMode.BRIGHTNESS_DRAG, sm.tryStartDrag(1L, 0f, 30f, 16f))
        sm.resetAllPointersUp()

        // Guest horizontal drag -> SEEK_DRAG blocked, and holds stay blocked
        sm.onPrimaryDown(1L, 500f, 300f, 1000f, canControlPlayback = false, isLockedOrSheetOpen = false, hasActiveSkipPrompt = false)
        assertEquals(ActiveGestureMode.IDLE, sm.tryStartDrag(1L, 80f, 0f, 16f))
        assertFalse(sm.wasPureTapCandidate())
        assertFalse(sm.tryActivateHold2x())
    }

    @Test
    fun fiveConsecutive2xCyclesRecoverImmediatelyForTapAndDrags() {
        val sm = PlayerGestureStateMachine()
        repeat(5) { cycle ->
            val pid = 100L + cycle

            // Hold center -> SPEED_2X activates -> vertical slide stays strictly locked out
            val gen = sm.onPrimaryDown(pid, 500f, 300f, 1000f, canControlPlayback = true, isLockedOrSheetOpen = false, hasActiveSkipPrompt = true)
            assertTrue(sm.tryActivateHold2x(gen))
            assertEquals(ActiveGestureMode.SPEED_2X, sm.mode)
            assertEquals(ActiveGestureMode.IDLE, sm.tryStartDrag(pid, 0f, -180f, 16f))
            assertEquals(ActiveGestureMode.IDLE, sm.tryStartDrag(pid, 0f, 180f, 16f))
            assertEquals(ActiveGestureMode.SPEED_2X, sm.mode)

            // Release -> immediately IDLE
            sm.forceReset()
            assertEquals(ActiveGestureMode.IDLE, sm.mode)
            assertFalse(sm.isPrimaryReleased)
            assertNull(sm.activePointerId)

            // Immediately usable for pure single-tap / center double-tap
            sm.onPrimaryDown(pid + 10, 500f, 300f, 1000f, canControlPlayback = true, isLockedOrSheetOpen = false, hasActiveSkipPrompt = false)
            assertTrue(sm.wasPureTapCandidate())
            sm.forceReset()

            // Immediately usable for right-side VOLUME_DRAG
            sm.onPrimaryDown(pid + 20, 820f, 300f, 1000f, canControlPlayback = true, isLockedOrSheetOpen = false, hasActiveSkipPrompt = false)
            assertEquals(ActiveGestureMode.VOLUME_DRAG, sm.tryStartDrag(pid + 20, 0f, -40f, 16f))
            sm.forceReset()

            // Immediately usable for left-side BRIGHTNESS_DRAG
            sm.onPrimaryDown(pid + 30, 180f, 300f, 1000f, canControlPlayback = true, isLockedOrSheetOpen = false, hasActiveSkipPrompt = false)
            assertEquals(ActiveGestureMode.BRIGHTNESS_DRAG, sm.tryStartDrag(pid + 30, 0f, 40f, 16f))
            sm.forceReset()
        }
    }

    @Test
    fun staleGenerationTimersCannotActivateHoldAfterReleaseOrNewTouch() {
        val sm = PlayerGestureStateMachine()

        // Stale SPEED_2X timer after onPrimaryUp()
        val gen1 = sm.onPrimaryDown(1L, 500f, 300f, 1000f, canControlPlayback = true, isLockedOrSheetOpen = false, hasActiveSkipPrompt = false)
        sm.onPrimaryUp()
        assertFalse(sm.isCurrentGeneration(gen1))
        assertFalse(sm.tryActivateHold2x(gen1))

        // Stale SPEED_2X timer after forceReset() and a brand-new onPrimaryDown()
        val gen2 = sm.onPrimaryDown(2L, 500f, 300f, 1000f, canControlPlayback = true, isLockedOrSheetOpen = false, hasActiveSkipPrompt = false)
        assertTrue(gen2 > gen1)
        assertFalse(sm.tryActivateHold2x(gen1))
        sm.forceReset()
        val gen3 = sm.onPrimaryDown(3L, 500f, 300f, 1000f, canControlPlayback = true, isLockedOrSheetOpen = false, hasActiveSkipPrompt = false)
        assertTrue(gen3 > gen2)
        assertFalse(sm.tryActivateHold2x(gen2))
        assertTrue(sm.tryActivateHold2x(gen3))
        sm.forceReset()

        // Stale HOLD_SKIP timer after release + new side touch
        val skipGen1 = sm.onPrimaryDown(4L, 120f, 300f, 1000f, canControlPlayback = true, isLockedOrSheetOpen = false, hasActiveSkipPrompt = true)
        sm.forceReset()
        val skipGen2 = sm.onPrimaryDown(5L, 880f, 300f, 1000f, canControlPlayback = true, isLockedOrSheetOpen = false, hasActiveSkipPrompt = true)
        assertFalse(sm.tryActivateHoldSkip(skipGen1))
        assertTrue(sm.tryActivateHoldSkip(skipGen2))
    }

    @Test
    fun multitouchDuring2xHandlesBothReleaseOrdersCleanly() {
        val sm = PlayerGestureStateMachine()

        // Order 1: primary lifts first while secondary stays down -> immediately exits SPEED_2X, locks secondary until full reset
        val gen1 = sm.onPrimaryDown(1L, 500f, 300f, 1000f, canControlPlayback = true, isLockedOrSheetOpen = false, hasActiveSkipPrompt = false)
        assertTrue(sm.tryActivateHold2x(gen1))
        assertFalse(sm.shouldProcessPointerMove(2L))
        assertEquals(ActiveGestureMode.IDLE, sm.tryStartDrag(2L, 0f, -100f, 16f))

        sm.onPrimaryUp()
        assertEquals(ActiveGestureMode.IDLE, sm.mode)
        assertTrue(sm.isPrimaryReleased)
        assertFalse(sm.tryActivateHold2x(gen1))
        assertFalse(sm.shouldProcessPointerMove(2L))
        assertEquals(ActiveGestureMode.IDLE, sm.tryStartDrag(2L, 0f, -100f, 16f))

        sm.resetAllPointersUp()
        assertEquals(ActiveGestureMode.IDLE, sm.mode)
        assertFalse(sm.isPrimaryReleased)
        assertNull(sm.activePointerId)

        // Next touch works immediately
        sm.onPrimaryDown(3L, 500f, 300f, 1000f, canControlPlayback = true, isLockedOrSheetOpen = false, hasActiveSkipPrompt = false)
        assertTrue(sm.wasPureTapCandidate())
        sm.resetAllPointersUp()

        // Order 2: secondary lifts first while primary stays down -> remains in SPEED_2X until primary lifts
        val gen2 = sm.onPrimaryDown(10L, 500f, 300f, 1000f, canControlPlayback = true, isLockedOrSheetOpen = false, hasActiveSkipPrompt = false)
        assertTrue(sm.tryActivateHold2x(gen2))
        assertFalse(sm.shouldProcessPointerMove(11L))
        assertEquals(ActiveGestureMode.IDLE, sm.tryStartDrag(11L, 0f, -120f, 16f))
        assertEquals(ActiveGestureMode.SPEED_2X, sm.mode)
        assertTrue(sm.shouldProcessPointerMove(10L))
        assertEquals(ActiveGestureMode.IDLE, sm.tryStartDrag(10L, 0f, -120f, 16f))

        sm.onPrimaryUp()
        assertEquals(ActiveGestureMode.IDLE, sm.mode)
        sm.resetAllPointersUp()
        assertNull(sm.activePointerId)
    }

    @Test
    fun freshPrimaryDownSelfHealsFromStuckStates() {
        val sm = PlayerGestureStateMachine()

        // Stuck in SPEED_2X (missed ACTION_UP)
        val gen1 = sm.onPrimaryDown(1L, 500f, 300f, 1000f, canControlPlayback = true, isLockedOrSheetOpen = false, hasActiveSkipPrompt = false)
        assertTrue(sm.tryActivateHold2x(gen1))
        val gen2 = sm.onPrimaryDown(2L, 500f, 300f, 1000f, canControlPlayback = true, isLockedOrSheetOpen = false, hasActiveSkipPrompt = false)
        assertTrue(gen2 > gen1)
        assertEquals(ActiveGestureMode.IDLE, sm.mode)
        assertFalse(sm.isPrimaryReleased)
        assertTrue(sm.wasPureTapCandidate())
        assertFalse(sm.tryActivateHold2x(gen1))

        // Stuck in HOLD_SKIP (missed ACTION_UP)
        val gen3 = sm.onPrimaryDown(3L, 120f, 300f, 1000f, canControlPlayback = true, isLockedOrSheetOpen = false, hasActiveSkipPrompt = true)
        assertTrue(sm.tryActivateHoldSkip(gen3))
        val gen4 = sm.onPrimaryDown(4L, 820f, 300f, 1000f, canControlPlayback = true, isLockedOrSheetOpen = false, hasActiveSkipPrompt = false)
        assertTrue(gen4 > gen3)
        assertEquals(ActiveGestureMode.IDLE, sm.mode)
        assertFalse(sm.isPrimaryReleased)
        assertEquals(ActiveGestureMode.VOLUME_DRAG, sm.tryStartDrag(4L, 0f, -40f, 16f))

        // Stuck in isPrimaryReleased == true (missed final pointer up)
        sm.onPrimaryUp()
        assertTrue(sm.isPrimaryReleased)
        val gen5 = sm.onPrimaryDown(5L, 500f, 300f, 1000f, canControlPlayback = true, isLockedOrSheetOpen = false, hasActiveSkipPrompt = false)
        assertTrue(gen5 > gen4)
        assertEquals(ActiveGestureMode.IDLE, sm.mode)
        assertFalse(sm.isPrimaryReleased)
        assertTrue(sm.wasPureTapCandidate())
    }
}
