package com.limelight.binding.input.touch;

import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;

import com.limelight.nvstream.NvConnection;

/**
 * Feeds finger events to {@link DirectMouseController}. Unlike {@link TouchContext}, a single
 * instance handles every finger, because its gestures depend on all of them.
 */
public class DirectMouseTouchContext {
    private final DirectMouseController controller;

    public DirectMouseTouchContext(final NvConnection conn, final View targetView, final Runnable toggleKeyboard) {
        final Handler handler = new Handler(Looper.getMainLooper());
        float density = targetView.getResources().getDisplayMetrics().density;

        controller = new DirectMouseController(new DirectMouseController.Output() {
            @Override
            public int getViewWidth() {
                return targetView.getWidth();
            }

            @Override
            public int getViewHeight() {
                return targetView.getHeight();
            }

            @Override
            public void sendPosition(int x, int y, int viewWidth, int viewHeight) {
                conn.sendMousePosition((short)x, (short)y, (short)viewWidth, (short)viewHeight);
            }

            @Override
            public void sendButtonDown(byte button) {
                conn.sendMouseButtonDown(button);
            }

            @Override
            public void sendButtonUp(byte button) {
                conn.sendMouseButtonUp(button);
            }

            @Override
            public void sendHighResScroll(short amount) {
                conn.sendMouseHighResScroll(amount);
            }

            @Override
            public void toggleKeyboard() {
                toggleKeyboard.run();
            }
        }, new DirectMouseController.Scheduler() {
            @Override
            public void postDelayed(Runnable runnable, long delayMs) {
                handler.postDelayed(runnable, delayMs);
            }

            @Override
            public void cancel(Runnable runnable) {
                handler.removeCallbacks(runnable);
            }
        }, Math.max(12 * density, 16));
    }

    /** The offsets convert the event's coordinates to be relative to the target view. */
    public boolean onTouchEvent(MotionEvent event, float xOffset, float yOffset) {
        int actionIndex = event.getActionIndex();

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN:
                controller.pointerDown(event.getPointerId(actionIndex),
                        event.getX(actionIndex) + xOffset, event.getY(actionIndex) + yOffset,
                        event.getEventTime());
                return true;

            case MotionEvent.ACTION_MOVE:
                int[] ids = new int[event.getPointerCount()];
                for (int i = 0; i < ids.length; i++) {
                    ids[i] = event.getPointerId(i);
                }

                float[] xs = new float[ids.length];
                float[] ys = new float[ids.length];
                for (int h = 0; h < event.getHistorySize(); h++) {
                    for (int i = 0; i < ids.length; i++) {
                        xs[i] = event.getHistoricalX(i, h) + xOffset;
                        ys[i] = event.getHistoricalY(i, h) + yOffset;
                    }
                    controller.pointersMoved(ids, xs, ys);
                }
                for (int i = 0; i < ids.length; i++) {
                    xs[i] = event.getX(i) + xOffset;
                    ys[i] = event.getY(i) + yOffset;
                }
                controller.pointersMoved(ids, xs, ys);
                return true;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP:
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        (event.getFlags() & MotionEvent.FLAG_CANCELED) != 0) {
                    controller.cancel();
                }
                else {
                    controller.pointerUp(event.getPointerId(actionIndex),
                            event.getX(actionIndex) + xOffset, event.getY(actionIndex) + yOffset,
                            event.getEventTime());
                }
                return true;

            case MotionEvent.ACTION_CANCEL:
                controller.cancel();
                return true;

            default:
                return false;
        }
    }

    public void cancelTouch() {
        controller.cancel();
    }
}
