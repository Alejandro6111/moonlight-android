package com.limelight.binding.input.touch;

import com.limelight.nvstream.input.MouseButtonPacket;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class DirectMouseControllerTest {
    private static final int WIDTH = 1000;
    private static final int HEIGHT = 500;
    private static final float SLOP = 16;

    private final List<String> sent = new ArrayList<>();
    private long now = 5000;

    private Runnable scheduled;
    private long scheduledTime;

    private final DirectMouseController controller = new DirectMouseController(new DirectMouseController.Output() {
        @Override
        public int getViewWidth() {
            return WIDTH;
        }

        @Override
        public int getViewHeight() {
            return HEIGHT;
        }

        @Override
        public void sendPosition(int x, int y, int viewWidth, int viewHeight) {
            assertEquals(WIDTH, viewWidth);
            assertEquals(HEIGHT, viewHeight);
            sent.add("move " + x + "," + y);
        }

        @Override
        public void sendButtonDown(byte button) {
            sent.add(name(button) + " down");
        }

        @Override
        public void sendButtonUp(byte button) {
            sent.add(name(button) + " up");
        }

        @Override
        public void sendHighResScroll(short amount) {
            sent.add("scroll " + amount);
        }

        @Override
        public void toggleKeyboard() {
            sent.add("keyboard");
        }

        private String name(byte button) {
            return button == MouseButtonPacket.BUTTON_LEFT ? "left" :
                    button == MouseButtonPacket.BUTTON_RIGHT ? "right" : "unexpected";
        }
    }, new DirectMouseController.Scheduler() {
        @Override
        public void postDelayed(Runnable runnable, long delayMs) {
            scheduled = runnable;
            scheduledTime = now + delayMs;
        }

        @Override
        public void cancel(Runnable runnable) {
            if (scheduled == runnable) {
                scheduled = null;
            }
        }
    }, SLOP);

    private void advance(long ms) {
        now += ms;
        if (scheduled != null && now >= scheduledTime) {
            Runnable runnable = scheduled;
            scheduled = null;
            runnable.run();
        }
    }

    private void down(int id, float x, float y) {
        controller.pointerDown(id, x, y, now);
    }

    private void up(int id, float x, float y) {
        controller.pointerUp(id, x, y, now);
    }

    private void move(int id, float x, float y) {
        controller.pointersMoved(new int[] { id }, new float[] { x }, new float[] { y });
    }

    private void moveBoth(float x0, float y0, float x1, float y1) {
        controller.pointersMoved(new int[] { 0, 1 }, new float[] { x0, x1 }, new float[] { y0, y1 });
    }

    private void assertSent(String... expected) {
        assertEquals(Arrays.asList(expected), sent);
        sent.clear();
    }

    @Test
    public void touchPressesLeftImmediately() {
        down(0, 100, 200);
        assertSent("move 100,200", "left down");
    }

    @Test
    public void holdingNeverBecomesRightClick() {
        down(0, 100, 200);
        sent.clear();

        advance(5000);
        assertSent();

        up(0, 100, 200);
        assertSent("move 100,200", "left up");
    }

    @Test
    public void fastTapLastsAtLeast30Ms() {
        down(0, 100, 200);
        advance(8);
        up(0, 101, 201);
        assertSent("move 100,200", "left down");

        advance(21);
        assertSent();
        advance(1);
        assertSent("move 100,200", "left up");
    }

    @Test
    public void tapOf30MsIsReleasedWithoutDelay() {
        down(0, 100, 200);
        advance(30);
        up(0, 100, 200);
        assertSent("move 100,200", "left down", "move 100,200", "left up");
    }

    @Test
    public void secondTapReleasesPendingClickFirst() {
        down(0, 100, 200);
        advance(5);
        up(0, 100, 200);
        advance(5);
        sent.clear();

        down(0, 300, 400);
        assertSent("left up", "move 300,400", "left down");

        // The first tap's timer must not release the second one
        advance(1000);
        assertSent();
    }

    @Test
    public void dragMovesContinuouslyWithLeftHeld() {
        down(0, 100, 200);
        move(0, 101, 200); // within dragSlop -> ignored as tap jitter
        move(0, 150, 220);
        move(0, 200, 240);
        advance(100);
        up(0, 200, 240);
        assertSent("move 100,200", "left down", "move 150,220", "move 200,240",
                "move 200,240", "left up");
    }

    @Test
    public void positionsAreClampedToTheView() {
        down(0, -50, 700);
        move(0, 1200, -1);
        assertSent("move 0,500", "left down", "move 1000,0");
    }

    @Test
    public void twoFingerTapIsRightClick() {
        down(0, 100, 200);
        advance(20);
        down(1, 300, 210);
        assertSent("move 100,200", "left down", "left up");

        moveBoth(103, 202, 298, 207);
        advance(80);
        up(0, 103, 202);
        advance(20);
        assertSent();
        up(1, 298, 207);
        assertSent("move 100,200", "right down");

        advance(34);
        assertSent();
        advance(1);
        assertSent("right up");
    }

    @Test
    public void slowTwoFingerTouchDoesNothing() {
        down(0, 100, 200);
        down(1, 300, 200);
        sent.clear();
        advance(350);
        up(1, 300, 200);
        up(0, 100, 200);
        assertSent();
    }

    @Test
    public void newTouchReleasesPendingRightClick() {
        down(0, 100, 200);
        down(1, 300, 200);
        up(1, 300, 200);
        up(0, 100, 200);
        sent.clear();

        advance(10);
        down(0, 50, 60);
        assertSent("right up", "move 50,60", "left down");
    }

    @Test
    public void twoFingerDragScrollsWithAverageMovement() {
        down(0, 100, 200);
        down(1, 300, 200);
        assertSent("move 100,200", "left down", "left up");

        // Average of 18 and 36 pixels: 1.5 notches
        moveBoth(100, 218, 300, 236);
        assertSent("scroll 180");
        moveBoth(100, 209, 300, 227);
        assertSent("scroll -60");

        advance(50);
        up(0, 100, 209);
        move(1, 320, 260);
        up(1, 320, 260);
        assertSent();
    }

    @Test
    public void slowScrollDoesNotLoseDistance() {
        down(0, 100, 200);
        down(1, 300, 200);
        sent.clear();

        for (int i = 1; i <= 180; i++) {
            moveBoth(100, 200 + i / 2f, 300, 200 + i / 2f);
        }

        int total = 0;
        for (String event : sent) {
            assertTrue(event, event.startsWith("scroll "));
            total += Integer.parseInt(event.substring("scroll ".length()));
        }
        // 90 pixels are 5 notches
        assertEquals(600, total, 1);
    }

    @Test
    public void threeFingerTapTogglesKeyboard() {
        down(0, 100, 200);
        down(1, 200, 200);
        down(2, 300, 200);
        assertSent("move 100,200", "left down", "left up");

        advance(100);
        up(2, 300, 200);
        up(1, 200, 200);
        up(0, 100, 200);
        assertSent("keyboard");
    }

    @Test
    public void slowThreeFingerTouchDoesNothing() {
        down(0, 100, 200);
        down(1, 200, 200);
        down(2, 300, 200);
        sent.clear();
        advance(300);
        up(2, 300, 200);
        up(1, 200, 200);
        up(0, 100, 200);
        assertSent();
    }

    @Test
    public void cancelReleasesHeldButton() {
        down(0, 100, 200);
        sent.clear();
        controller.cancel();
        assertSent("left up");

        up(0, 100, 200);
        controller.cancel();
        assertSent();
    }

    @Test
    public void cancelReleasesPendingButtonOnce() {
        down(0, 100, 200);
        up(0, 100, 200);
        sent.clear();
        controller.cancel();
        assertSent("left up");
        advance(1000);
        assertSent();
    }

    @Test
    public void repeatedPointerStartsNewGesture() {
        down(0, 100, 200);
        sent.clear();
        // The up event was lost
        down(0, 300, 400);
        assertSent("left up", "move 300,400", "left down");
    }
}
