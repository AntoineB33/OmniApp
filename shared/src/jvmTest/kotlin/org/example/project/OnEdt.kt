package org.example.project

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.scene.ComposeScenePointer
import javax.swing.SwingUtilities

/**
 * Runs [block] on the AWT event thread — **every test that drives an `ImageComposeScene` does it there.**
 *
 * Compose's `GlobalSnapshotManager` sends the snapshot apply notifications on that thread, under the
 * `SnapshotStateObserver` lock of every live scene, and through it resumes the scene's `FlushCoroutineDispatcher`
 * (its lock). A scene rendered on the test thread takes the two locks in the other order: the JVM deadlocks, for
 * good (2026-11-15: `LateralMenuShiftTest` 39 min, `CheckBoxDropDownRenderTest` 28 min, under four test JVMs). One
 * thread for both, and the two can no longer cross.
 */
internal fun <T> onEdt(block: () -> T): T {
    if (SwingUtilities.isEventDispatchThread()) return block().also { failOnUiContract() }
    var result: Result<T>? = null
    SwingUtilities.invokeAndWait { result = runCatching(block) }
    return result!!.getOrThrow().also { failOnUiContract() }
}

/**
 * Anomaly 2026-12-10: what a scene drew against the UI's own rules ([org.example.project.ui.UiContract]) fails the test
 * that drew it — every test of a scene runs here, so every menu any of them opens is held to it.
 */
private fun failOnUiContract() {
    val told = org.example.project.ui.UiContract.take()
    if (told.isNotEmpty()) throw AssertionError("the UI broke its own rules: $told")
}

/**
 * One event of a finger **as a touch screen sends it**: a pointer that touches, and no button (Android's
 * `MotionEvent.getButtonState` is 0 under a finger). `sendPointerEvent(position, type = PointerType.Touch)` presses the
 * mouse's main button for it, which no phone does: gestures no finger could reach passed their tests (anomaly 2027-01-02).
 */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
internal fun ImageComposeScene.sendFinger(type: PointerEventType, at: Offset, timeMillis: Long) {
    onEdt {
        sendPointerEvent(
            eventType = type,
            pointers = listOf(ComposeScenePointer(PointerId(7L), at, pressed = type != PointerEventType.Release, type = PointerType.Touch)),
            timeMillis = timeMillis,
        )
    }
}

/**
 * Where a finger that swipes by [by] is at each of [steps] events: past the touch slop at the first. **A press is held for as
 * long as the test's own frames take** (a long-press is timed by the clock, not by the events): on a loaded machine a finger that
 * crept off its spot had opened a menu before it swiped.
 */
internal fun swipeSteps(by: Float, steps: Int): List<Float> {
    val off = if (by < 0f) -TOUCH_SLOP_LEFT else TOUCH_SLOP_LEFT
    return (0 until steps).map { off + (by - off) * it / (steps - 1) }
}

private const val TOUCH_SLOP_LEFT = 24f
