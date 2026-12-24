package com.limelight.binding.input.touch;

import com.limelight.nvstream.input.MouseButtonPacket;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Gesture logic for direct mouse mode: the finger is the mouse button. It has no Android
 * dependencies, so it can be unit tested on the JVM. All methods must be called on one thread.
 *
 * Pointers are tracked by ID rather than index. IDs are unique within a window even when Android
 * splits the fingers of a gesture between the StreamView and the background view.
 */
public final class DirectMouseController {
    /** Games polling input at 60 Hz miss clicks shorter than this. */
    static final long MIN_LEFT_CLICK_MS = 30;
    static final long RIGHT_CLICK_MS = 35;
    static final long TWO_FINGER_TAP_MS = 350;
    static final long THREE_FINGER_TAP_MS = 300;

    /** Two finger travel, in pixels, equivalent to one notch of a mouse wheel. */
    static final float SCROLL_PIXELS_PER_NOTCH = 18f;
    static final int WHEEL_DELTA = 120;

    public interface Output {
        int getViewWidth();
        int getViewHeight();
        void sendPosition(int x, int y, int viewWidth, int viewHeight);
        void sendButtonDown(byte button);
        void sendButtonUp(byte button);
        void sendHighResScroll(short amount);
        void toggleKeyboard();
    }

    public interface Scheduler {
        void postDelayed(Runnable runnable, long delayMs);
        void cancel(Runnable runnable);
    }

    private static final class Pointer {
        final float startX, startY;
        float lastX, lastY;

        Pointer(float x, float y) {
            startX = lastX = x;
            startY = lastY = y;
        }
    }

    private static final byte NO_BUTTON = 0;

    private final Output output;
    private final Scheduler scheduler;
    private final float dragSlop;

    private final Map<Integer, Pointer> pointers = new LinkedHashMap<>();
    private int maxPointers;
    private boolean dragged;
    private boolean leftHeld;
    private long downTime;
    private long threeFingerDownTime;
    private float initialX, initialY;
    private float pendingScrollPixels;

    // A button whose release is waiting for the minimum pulse to elapse
    private byte pendingButton = NO_BUTTON;
    private float pendingX, pendingY;
    private final Runnable pendingReleaseRunnable = this::onPendingReleaseElapsed;

    public DirectMouseController(Output output, Scheduler scheduler, float dragSlop) {
        this.output = output;
        this.scheduler = scheduler;
        this.dragSlop = dragSlop;
    }

    public void pointerDown(int id, float x, float y, long eventTime) {
        if (pointers.containsKey(id)) {
            // We never saw this pointer go up, so the previous gesture is stale
            cancel();
        }

        boolean isFirstPointer = pointers.isEmpty();
        pointers.put(id, new Pointer(x, y));

        if (isFirstPointer) {
            releasePendingButton();

            maxPointers = 1;
            dragged = false;
            downTime = eventTime;
            initialX = x;
            initialY = y;
            pendingScrollPixels = 0;

            sendPosition(x, y);
            output.sendButtonDown(MouseButtonPacket.BUTTON_LEFT);
            leftHeld = true;
        }
        else {
            maxPointers = Math.max(maxPointers, pointers.size());
            releaseLeft();

            if (pointers.size() == 3) {
                threeFingerDownTime = eventTime;
            }
        }
    }

    /** Processes the pointers of one motion sample together, so scrolling follows their average. */
    public void pointersMoved(int[] ids, float[] xs, float[] ys) {
        float deltaYSum = 0;
        for (int i = 0; i < ids.length; i++) {
            Pointer pointer = pointers.get(ids[i]);
            if (pointer == null) {
                continue;
            }

            deltaYSum += ys[i] - pointer.lastY;
            moveTo(pointer, xs[i], ys[i]);

            if (leftHeld && dragged) {
                // Only the first finger can be down while the left button is held;
                // ignore tiny fingertip jitter before dragSlop so taps stay crisp
                sendPosition(xs[i], ys[i]);
            }
        }

        if (pointers.size() == 2 && maxPointers == 2) {
            pendingScrollPixels += deltaYSum / 2;
            if (dragged) {
                sendPendingScroll();
            }
        }
    }

    public void pointerUp(int id, float x, float y, long eventTime) {
        Pointer pointer = pointers.remove(id);
        if (pointer == null) {
            return;
        }

        moveTo(pointer, x, y);

        if (!pointers.isEmpty()) {
            return;
        }

        if (maxPointers == 1) {
            if (leftHeld) {
                leftHeld = false;
                float releaseX = dragged ? x : initialX;
                float releaseY = dragged ? y : initialY;
                long remainingMs = Math.max(0, MIN_LEFT_CLICK_MS - (eventTime - downTime));
                if (remainingMs > 0) {
                    scheduleRelease(MouseButtonPacket.BUTTON_LEFT, releaseX, releaseY, remainingMs);
                }
                else {
                    sendPosition(releaseX, releaseY);
                    output.sendButtonUp(MouseButtonPacket.BUTTON_LEFT);
                }
            }
        }
        else if (maxPointers == 2) {
            if (!dragged && eventTime - downTime < TWO_FINGER_TAP_MS) {
                sendPosition(initialX, initialY);
                output.sendButtonDown(MouseButtonPacket.BUTTON_RIGHT);
                scheduleRelease(MouseButtonPacket.BUTTON_RIGHT, initialX, initialY, RIGHT_CLICK_MS);
            }
        }
        else if (eventTime - threeFingerDownTime < THREE_FINGER_TAP_MS) {
            output.toggleKeyboard();
        }
    }

    /** Abandons the current gesture and releases any button that is still down on the host. */
    public void cancel() {
        releasePendingButton();
        releaseLeft();
        pointers.clear();
    }

    private void moveTo(Pointer pointer, float x, float y) {
        pointer.lastX = x;
        pointer.lastY = y;
        if (Math.hypot(x - pointer.startX, y - pointer.startY) > dragSlop) {
            dragged = true;
        }
    }

    private void sendPendingScroll() {
        int amount = (int)(pendingScrollPixels * WHEEL_DELTA / SCROLL_PIXELS_PER_NOTCH);
        if (amount != 0) {
            // Keep the fraction we couldn't send so slow drags don't lose distance
            pendingScrollPixels -= amount * SCROLL_PIXELS_PER_NOTCH / WHEEL_DELTA;
            output.sendHighResScroll((short)Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, amount)));
        }
    }

    private void releaseLeft() {
        if (leftHeld) {
            leftHeld = false;
            output.sendButtonUp(MouseButtonPacket.BUTTON_LEFT);
        }
    }

    private void scheduleRelease(byte button, float x, float y, long delayMs) {
        pendingButton = button;
        pendingX = x;
        pendingY = y;
        scheduler.postDelayed(pendingReleaseRunnable, delayMs);
    }

    private void onPendingReleaseElapsed() {
        byte button = pendingButton;
        if (button == NO_BUTTON) {
            return;
        }

        pendingButton = NO_BUTTON;
        if (button == MouseButtonPacket.BUTTON_LEFT) {
            sendPosition(pendingX, pendingY);
        }
        output.sendButtonUp(button);
    }

    private void releasePendingButton() {
        if (pendingButton != NO_BUTTON) {
            scheduler.cancel(pendingReleaseRunnable);
            output.sendButtonUp(pendingButton);
            pendingButton = NO_BUTTON;
        }
    }

    private void sendPosition(float x, float y) {
        int width = output.getViewWidth();
        int height = output.getViewHeight();
        output.sendPosition(
                (int)Math.max(0, Math.min(x, width)),
                (int)Math.max(0, Math.min(y, height)),
                width, height);
    }
}
