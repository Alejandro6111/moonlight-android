package com.limelight.cwt;

import android.annotation.SuppressLint;
import android.content.Context;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.LinearLayout;

/**
 * Container that can be dragged from any point, including its buttons, and that consumes every
 * touch and mouse event so none reaches the stream below.
 */
@SuppressLint("ViewConstructor")
final class CwtFloatingPill extends LinearLayout {
    interface DragListener {
        void onDrag(float left, float top);
        void onDragFinished();
    }

    private final DragListener dragListener;
    private final int touchSlop;

    private int activePointerId = MotionEvent.INVALID_POINTER_ID;
    private View pressedButton;
    private boolean dragging;
    // Touch position inside the pill, which has to stay under the finger while dragging
    private float grabX, grabY;

    CwtFloatingPill(Context context, DragListener dragListener) {
        super(context);
        this.dragListener = dragListener;
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();

        // Gamepad and keyboard focus must stay in the StreamView
        setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        setFocusable(false);
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent event) {
        return true;
    }

    @Override
    public boolean onGenericMotionEvent(MotionEvent event) {
        return true;
    }

    // Buttons are clicked with performClick(). The pill itself isn't clickable.
    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                activePointerId = event.getPointerId(0);
                grabX = event.getX();
                grabY = event.getY();
                dragging = false;
                setPressedButton(findButton(grabX, grabY));
                break;

            case MotionEvent.ACTION_MOVE:
                int index = event.findPointerIndex(activePointerId);
                if (index >= 0) {
                    float dx = event.getX(index) - grabX;
                    float dy = event.getY(index) - grabY;
                    if (!dragging && Math.hypot(dx, dy) > touchSlop) {
                        dragging = true;
                        setPressedButton(null);
                    }
                    if (dragging) {
                        dragListener.onDrag(getX() + dx, getY() + dy);
                    }
                }
                break;

            case MotionEvent.ACTION_POINTER_UP:
                if (event.getPointerId(event.getActionIndex()) == activePointerId) {
                    finishGesture(true);
                }
                break;

            case MotionEvent.ACTION_UP:
                finishGesture(true);
                break;

            case MotionEvent.ACTION_CANCEL:
                finishGesture(false);
                break;
        }
        return true;
    }

    private void finishGesture(boolean click) {
        if (activePointerId == MotionEvent.INVALID_POINTER_ID) {
            return;
        }
        activePointerId = MotionEvent.INVALID_POINTER_ID;

        View button = pressedButton;
        setPressedButton(null);
        if (dragging) {
            dragging = false;
            dragListener.onDragFinished();
        }
        else if (click && button != null) {
            button.performClick();
        }
    }

    private void setPressedButton(View button) {
        if (pressedButton != null) {
            pressedButton.setPressed(false);
        }
        pressedButton = button;
        if (button != null) {
            button.setPressed(true);
        }
    }

    private View findButton(float x, float y) {
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child.isClickable() && x >= child.getLeft() && x < child.getRight() &&
                    y >= child.getTop() && y < child.getBottom()) {
                return child;
            }
        }
        return null;
    }
}
