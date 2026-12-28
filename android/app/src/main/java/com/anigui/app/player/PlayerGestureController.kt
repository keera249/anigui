package com.anigui.app.player

import kotlin.math.abs

const val LEFT_ZONE_FRACTION = 0.30f
const val RIGHT_ZONE_START_FRACTION = 0.70f
const val HOLD_2X_DELAY_MS = 320L
const val HOLD_SKIP_ENGAGE_DELAY_MS = 220L
const val HOLD_SKIP_FILL_DURATION_MS = 1480L
const val HORIZONTAL_DRAG_DOMINANCE_RATIO = 1.15f

enum class PlayerTouchZone {
    LEFT,
    CENTER,
    RIGHT
}

enum class PhysicalHudSide {
    LEFT,
    RIGHT
}

enum class ActiveGestureMode {
    IDLE,
    SPEED_2X,
    HOLD_SKIP,
    VOLUME_DRAG,
    BRIGHTNESS_DRAG,
    SEEK_DRAG
}

enum class ScheduledHoldKind {
    NONE,
    SPEED_2X,
    HOLD_SKIP
}

data class HoldSkipUiState(
    val progress: Float,
    val side: PlayerTouchZone,
    val label: String,
    val isNextAction: Boolean
)

fun classifyHorizontalZone(x: Float, viewportWidth: Float): PlayerTouchZone {
    if (viewportWidth <= 0f) return PlayerTouchZone.CENTER
    return when {
        x < viewportWidth * LEFT_ZONE_FRACTION -> PlayerTouchZone.LEFT
        x > viewportWidth * RIGHT_ZONE_START_FRACTION -> PlayerTouchZone.RIGHT
        else -> PlayerTouchZone.CENTER
    }
}

fun hudSideForGesture(mode: ActiveGestureMode): PhysicalHudSide? = when (mode) {
    ActiveGestureMode.VOLUME_DRAG -> PhysicalHudSide.LEFT
    ActiveGestureMode.BRIGHTNESS_DRAG -> PhysicalHudSide.RIGHT
    else -> null
}

class PlayerGestureStateMachine {
    var mode: ActiveGestureMode = ActiveGestureMode.IDLE
        private set
    var activePointerId: Long? = null
        private set
    var downX: Float = 0f
        private set
    var downY: Float = 0f
        private set
    var viewportWidth: Float = 0f
        private set
    var downZone: PlayerTouchZone = PlayerTouchZone.CENTER
        private set
    var isPrimaryReleased: Boolean = false
        private set
    var gestureGeneration: Long = 0L
        private set

    private var holdBlocked: Boolean = false
    private var canControlPlayback: Boolean = true
    private var isLockedOrSheetOpen: Boolean = false
    private var hasActiveSkipPrompt: Boolean = false
    private var everLeftIdle: Boolean = false

    fun onPrimaryDown(
        pointerId: Long,
        x: Float,
        y: Float,
        viewportWidth: Float,
        canControlPlayback: Boolean,
        isLockedOrSheetOpen: Boolean,
        hasActiveSkipPrompt: Boolean
    ): Long {
        mode = ActiveGestureMode.IDLE
        activePointerId = pointerId
        downX = x
        downY = y
        this.viewportWidth = viewportWidth
        downZone = classifyHorizontalZone(x, viewportWidth)
        isPrimaryReleased = false
        holdBlocked = false
        everLeftIdle = false
        this.canControlPlayback = canControlPlayback
        this.isLockedOrSheetOpen = isLockedOrSheetOpen
        this.hasActiveSkipPrompt = hasActiveSkipPrompt
        gestureGeneration++
        return gestureGeneration
    }

    fun isCurrentGeneration(generation: Long): Boolean = generation == gestureGeneration

    fun scheduledHoldKind(): ScheduledHoldKind {
        if (isLockedOrSheetOpen || !canControlPlayback || holdBlocked || mode != ActiveGestureMode.IDLE || isPrimaryReleased) {
            return ScheduledHoldKind.NONE
        }
        return if (hasActiveSkipPrompt) {
            if (downZone == PlayerTouchZone.LEFT || downZone == PlayerTouchZone.RIGHT) {
                ScheduledHoldKind.HOLD_SKIP
            } else {
                ScheduledHoldKind.SPEED_2X
            }
        } else {
            ScheduledHoldKind.SPEED_2X
        }
    }

    fun tryActivateHold2x(expectedGeneration: Long? = null): Boolean {
        if ((expectedGeneration != null && expectedGeneration != gestureGeneration) ||
            activePointerId == null ||
            isPrimaryReleased ||
            isLockedOrSheetOpen ||
            !canControlPlayback ||
            holdBlocked ||
            mode != ActiveGestureMode.IDLE ||
            scheduledHoldKind() != ScheduledHoldKind.SPEED_2X
        ) {
            return false
        }
        mode = ActiveGestureMode.SPEED_2X
        everLeftIdle = true
        return true
    }

    fun tryActivateHoldSkip(expectedGeneration: Long? = null): Boolean {
        if ((expectedGeneration != null && expectedGeneration != gestureGeneration) ||
            activePointerId == null ||
            isPrimaryReleased ||
            isLockedOrSheetOpen ||
            !canControlPlayback ||
            holdBlocked ||
            mode != ActiveGestureMode.IDLE ||
            scheduledHoldKind() != ScheduledHoldKind.HOLD_SKIP
        ) {
            return false
        }
        mode = ActiveGestureMode.HOLD_SKIP
        everLeftIdle = true
        return true
    }

    fun tryStartDrag(
        pointerId: Long,
        dx: Float,
        dy: Float,
        touchSlop: Float
    ): ActiveGestureMode {
        if (pointerId != activePointerId || isPrimaryReleased || isLockedOrSheetOpen || mode != ActiveGestureMode.IDLE) {
            return ActiveGestureMode.IDLE
        }
        if ((dx * dx + dy * dy) < (touchSlop * touchSlop)) {
            return ActiveGestureMode.IDLE
        }
        holdBlocked = true
        everLeftIdle = true
        return if (abs(dx) > abs(dy) * HORIZONTAL_DRAG_DOMINANCE_RATIO) {
            if (canControlPlayback) {
                mode = ActiveGestureMode.SEEK_DRAG
                ActiveGestureMode.SEEK_DRAG
            } else {
                ActiveGestureMode.IDLE
            }
        } else if (downX < viewportWidth * 0.5f) {
            mode = ActiveGestureMode.BRIGHTNESS_DRAG
            ActiveGestureMode.BRIGHTNESS_DRAG
        } else {
            mode = ActiveGestureMode.VOLUME_DRAG
            ActiveGestureMode.VOLUME_DRAG
        }
    }

    fun shouldProcessPointerMove(pointerId: Long): Boolean {
        return pointerId == activePointerId && !isPrimaryReleased
    }

    fun onPrimaryUp() {
        mode = ActiveGestureMode.IDLE
        isPrimaryReleased = true
        holdBlocked = true
        gestureGeneration++
    }

    fun wasPureTapCandidate(): Boolean {
        return !everLeftIdle && !holdBlocked && mode == ActiveGestureMode.IDLE
    }

    fun forceReset() {
        mode = ActiveGestureMode.IDLE
        activePointerId = null
        isPrimaryReleased = false
        holdBlocked = false
        everLeftIdle = false
        gestureGeneration++
    }

    fun resetAllPointersUp() {
        forceReset()
    }
}
