package ru.electromontazh.lite;

import static org.junit.Assert.*;
import android.content.Context;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ScaleGestureDetector;
import android.widget.LinearLayout;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowLooper;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, shadows = ModelGestureTest.RealScaleDetector.class)
public class ModelGestureTest {
    // The default shadow does not process pinch/QuickScale; exercise the Android detector itself.
    @Implements(value = ScaleGestureDetector.class, callThroughByDefault = true)
    public static class RealScaleDetector {}
    private final Context context = RuntimeEnvironment.getApplication();
    private final View surface = new View(context);
    private int resets, picks, zooms, longPresses;
    private float orbitX, orbitY, panX;
    private float touchY = 300;
    private long down;
    private int singlePointerId;
    private final View.OnTouchListener input = UdxModelViewer.gestures(context, () -> resets++,
            (x, y) -> picks++, (x, y) -> longPresses++, (dx, dy) -> { orbitX += dx; orbitY += dy; },
            (dx, dy) -> panX += dx, factor -> zooms++);

    public ModelGestureTest() { new LinearLayout(context).addView(surface); }

    private void event(int delay, int action, float... xs) {
        ShadowLooper.idleMainLooper(delay);
        long now = SystemClock.uptimeMillis();
        if (action == MotionEvent.ACTION_DOWN) { down = now; singlePointerId = 0; }
        MotionEvent.PointerProperties[] pp = new MotionEvent.PointerProperties[xs.length];
        MotionEvent.PointerCoords[] pc = new MotionEvent.PointerCoords[xs.length];
        for (int i = 0; i < xs.length; i++) {
            pp[i] = new MotionEvent.PointerProperties(); pp[i].id = xs.length == 1 ? singlePointerId : i; pp[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
            pc[i] = new MotionEvent.PointerCoords(); pc[i].x = xs[i]; pc[i].y = touchY; pc[i].pressure = 1; pc[i].size = 1;
        }
        MotionEvent e = MotionEvent.obtain(down, now, action, xs.length, pp, pc, 0, 0, 1, 1, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0);
        assertTrue(input.onTouch(surface, e)); e.recycle();
        if ((action & MotionEvent.ACTION_MASK) == MotionEvent.ACTION_POINTER_UP) singlePointerId = 1 - (action >> 8);
    }

    @Test public void doubleTapResetsOnlyAfterTheSecondFingerIsReleased() {
        event(0, MotionEvent.ACTION_DOWN, 100);
        event(20, MotionEvent.ACTION_UP, 100);
        event(100, MotionEvent.ACTION_DOWN, 100);
        assertEquals(0, resets);
        event(20, MotionEvent.ACTION_UP, 100);
        assertEquals(1, resets);
    }

    @Test public void tapThenDragRotatesWithoutResetting() {
        event(0, MotionEvent.ACTION_DOWN, 100);
        event(20, MotionEvent.ACTION_UP, 100);
        event(100, MotionEvent.ACTION_DOWN, 100);
        touchY += ViewConfiguration.get(context).getScaledTouchSlop() * 4;
        event(20, MotionEvent.ACTION_MOVE, 100 + ViewConfiguration.get(context).getScaledTouchSlop() * 4);
        touchY += ViewConfiguration.get(context).getScaledTouchSlop() * 4;
        event(20, MotionEvent.ACTION_MOVE, 250);
        event(20, MotionEvent.ACTION_UP, 250);
        assertEquals(0, resets);
        assertTrue(orbitX > 0);
        assertEquals("one-finger rotation must not activate QuickScale", 0, zooms);
    }

    @Test public void liftingEitherPointerDoesNotRotateTheRemainingFinger() {
        for (int lifted = 0; lifted < 2; lifted++) {
            event(500, MotionEvent.ACTION_DOWN, 100);
            event(20, MotionEvent.ACTION_POINTER_DOWN | 256, 100, 500);
            event(20, MotionEvent.ACTION_POINTER_UP | (lifted << 8), 100, 500);
            event(20, MotionEvent.ACTION_MOVE, lifted == 0 ? 500 : 100);
            event(20, MotionEvent.ACTION_UP, lifted == 0 ? 500 : 100);
            assertEquals("lifting pointer " + lifted, 0, orbitX, 0);
        }
        assertEquals(0, orbitX, 0);
        assertEquals(0, orbitY, 0);
        assertEquals(0, resets);
    }

    @Test public void panAndMultitouchAfterATapDoNotResetTheView() {
        event(0, MotionEvent.ACTION_DOWN, 100);
        event(20, MotionEvent.ACTION_UP, 100);
        event(100, MotionEvent.ACTION_DOWN, 100);
        event(20, MotionEvent.ACTION_POINTER_DOWN | 256, 100, 500);
        event(20, MotionEvent.ACTION_MOVE, 100, 500);
        event(20, MotionEvent.ACTION_MOVE, 150, 650);
        event(20, MotionEvent.ACTION_MOVE, 200, 800);
        event(20, MotionEvent.ACTION_POINTER_UP | 256, 200, 800);
        event(20, MotionEvent.ACTION_UP, 200);
        assertTrue(panX > 0);
        assertTrue("two-finger pinch still zooms", zooms > 0);
        assertEquals(0, resets);
    }

    @Test public void secondReleaseOutsideTouchSlopDoesNotResetEvenWithoutMoveEvents() {
        event(0, MotionEvent.ACTION_DOWN, 100);
        event(20, MotionEvent.ACTION_UP, 100);
        event(100, MotionEvent.ACTION_DOWN, 100);
        event(20, MotionEvent.ACTION_UP, 250);
        assertEquals(0, resets);
    }

    @Test public void singleTapStillPicksThePart() {
        event(0, MotionEvent.ACTION_DOWN, 100);
        event(20, MotionEvent.ACTION_UP, 100);
        ShadowLooper.idleMainLooper(ViewConfiguration.getDoubleTapTimeout() + 1);
        assertEquals(1, picks);
        assertEquals(0, resets);
    }

    /** Owner, 21.10.2026: holding a finger on a part opens its menu; a tap still only selects. */
    @Test public void holdingAFingerOpensTheMenuWithoutTurningTheModel() {
        event(0, MotionEvent.ACTION_DOWN, 100);
        ShadowLooper.idleMainLooper(ViewConfiguration.getLongPressTimeout() + ViewConfiguration.getTapTimeout() + 50);
        assertEquals(1, longPresses);
        event(10, MotionEvent.ACTION_MOVE, 160);
        assertEquals("the finger under the menu does not orbit", 0f, orbitX, 0f);
        event(10, MotionEvent.ACTION_UP, 160);
        ShadowLooper.idleMainLooper(ViewConfiguration.getDoubleTapTimeout() + 1);
        assertEquals("a long press is not also a tap", 0, picks);
        event(10, MotionEvent.ACTION_DOWN, 100);
        event(10, MotionEvent.ACTION_MOVE, 140);
        assertTrue("the next touch orbits again", orbitX > 0);
    }
}
