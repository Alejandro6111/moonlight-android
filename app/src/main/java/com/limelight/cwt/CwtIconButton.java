package com.limelight.cwt;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/** A square button of the floating pill. Icons are drawn on a 24x24 grid. */
@SuppressLint("ViewConstructor")
final class CwtIconButton extends View {
    enum Icon { CAMERA, CHECK, RECORD, STOP, POWER }

    static final int PAPER = 0xFFDCE3E6;
    static final int CORAL = 0xFFF2643D;
    private static final int PRESSED_BACKGROUND = 0xFF2A3338;
    private static final int HIGHLIGHTED_BACKGROUND = 0x44F2643D;

    private static final float ICON_SIZE_DP = 22;
    private static final float CORNER_RADIUS_DP = 4;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path path = new Path();
    private final float density;
    private Icon icon;
    private boolean highlighted;

    CwtIconButton(Context context, Icon icon) {
        super(context);
        this.icon = icon;
        density = getResources().getDisplayMetrics().density;
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
    }

    void setIcon(Icon icon, boolean highlighted, String description) {
        this.icon = icon;
        this.highlighted = highlighted;
        setContentDescription(description);
        invalidate();
    }

    @Override
    protected void drawableStateChanged() {
        super.drawableStateChanged();
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (isPressed() || highlighted) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(isPressed() ? PRESSED_BACKGROUND : HIGHLIGHTED_BACKGROUND);
            rect.set(0, 0, getWidth(), getHeight());
            canvas.drawRoundRect(rect, CORNER_RADIUS_DP * density, CORNER_RADIUS_DP * density, paint);
        }

        float scale = ICON_SIZE_DP * density / 24;
        canvas.translate((getWidth() - 24 * scale) / 2, (getHeight() - 24 * scale) / 2);
        canvas.scale(scale, scale);

        paint.setColor(highlighted ? CORAL : PAPER);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2);
        path.reset();

        switch (icon) {
            case CAMERA:
                path.moveTo(3, 7);
                path.lineTo(7, 7);
                path.lineTo(9, 4);
                path.lineTo(15, 4);
                path.lineTo(17, 7);
                path.lineTo(21, 7);
                path.lineTo(21, 19);
                path.lineTo(3, 19);
                path.close();
                canvas.drawPath(path, paint);
                canvas.drawCircle(12, 13, 3.5f, paint);
                break;
            case CHECK:
                path.moveTo(5, 12.5f);
                path.lineTo(10, 17.5f);
                path.lineTo(19.5f, 7);
                canvas.drawPath(path, paint);
                break;
            case RECORD:
                canvas.drawCircle(12, 12, 9, paint);
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(12, 12, 5, paint);
                break;
            case STOP:
                paint.setStyle(Paint.Style.FILL);
                rect.set(4.5f, 4.5f, 19.5f, 19.5f);
                canvas.drawRoundRect(rect, 2, 2, paint);
                break;
            case POWER:
                rect.set(4, 5, 20, 21);
                canvas.drawArc(rect, -50, 280, false, paint);
                canvas.drawLine(12, 3, 12, 11, paint);
                break;
        }
    }
}
