package com.zhiti.roleplay;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.Scroller;

/**
 * Pages laid out side by side and dragged with the finger.
 *
 * Pages may have different widths: the conversation drawer is narrow, the rest
 * are full screen. That single mechanism gives finger tracking to both page
 * switching and drawer opening, so there is no second gesture path to keep in
 * sync (and no z-order juggling, hence no flicker).
 */
final class Pager extends ViewGroup {

    interface Callback {
        View page(int index);

        /** Width in pixels for this page; 0 means "use the screen width". */
        int pageWidth(int index);

        void onSettled(int index);
        void onSwipeStart();
    }

    private static final int COUNT = 3;

    private final Callback callback;
    private final Scroller scroller;
    private final int touchSlop;
    private final int minFling;
    private final int maxFling;
    private float lastBlur = -1f;
    private android.graphics.RenderEffect blur;

    private final int[] start = new int[COUNT];
    private final int[] width = new int[COUNT];
    private int contentWidth;

    private int current = 1;
    private float downX;
    private float downY;
    private boolean dragging;
    private VelocityTracker tracker;

    Pager(Context context, Callback callback) {
        super(context);
        this.callback = callback;
        this.scroller = new Scroller(context, new DecelerateInterpolator(1.4f));
        ViewConfiguration configuration = ViewConfiguration.get(context);
        this.touchSlop = configuration.getScaledTouchSlop();
        this.minFling = configuration.getScaledMinimumFlingVelocity();
        this.maxFling = configuration.getScaledMaximumFlingVelocity();
        setWillNotDraw(false);
    }

    /**
     * Recreates every page from the factory and keeps the current one in view.
     * Used when colours change: pages capture the palette while they are built.
     */
    void rebuildPages() {
        scroller.abortAnimation();
        removeAllViews();
        for (int i = 0; i < COUNT; i++) {
            addView(callback.page(i));
        }
        requestLayout();
        invalidate();
        final int keep = current;
        post(() -> scrollTo(start[keep], 0));
    }

    int currentPage() {
        return current;
    }

    int pageStart(int index) {
        return start[Math.max(0, Math.min(COUNT - 1, index))];
    }

    void setPage(int index, boolean animate) {
        int target = Math.max(0, Math.min(COUNT - 1, index));
        int destination = start[target];
        if (target == current && getScrollX() == destination) {
            return;
        }
        current = target;
        if (animate) {
            scroller.startScroll(getScrollX(), 0, destination - getScrollX(), 0, 260);
            invalidate();
        } else {
            scroller.abortAnimation();
            scrollTo(destination, 0);
        }
        callback.onSettled(current);
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int screen = MeasureSpec.getSize(widthSpec);
        int height = MeasureSpec.getSize(heightSpec);
        setMeasuredDimension(screen, height);

        int cursor = 0;
        for (int i = 0; i < COUNT; i++) {
            View child = ensurePage(i);
            int wanted = callback.pageWidth(i);
            int pageWidth = wanted > 0 ? Math.min(wanted, screen) : screen;
            width[i] = pageWidth;
            start[i] = cursor;
            cursor += pageWidth;
            child.measure(MeasureSpec.makeMeasureSpec(pageWidth, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
        }
        contentWidth = cursor;
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        for (int i = 0; i < COUNT; i++) {
            View child = getChildAt(i);
            if (child != null) {
                child.layout(start[i], 0, start[i] + width[i], getHeight());
            }
        }
        int maxScroll = Math.max(0, contentWidth - getWidth());
        int wanted = Math.min(start[current], maxScroll);
        if (getScrollX() != wanted) {
            scrollTo(wanted, 0);
        }
    }

    private View ensurePage(int index) {
        while (getChildCount() <= index) {
            addView(callback.page(getChildCount()));
        }
        return getChildAt(index);
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = event.getX();
                downY = event.getY();
                dragging = false;
                scroller.abortAnimation();
                track(event);
                break;
            case MotionEvent.ACTION_MOVE:
                float dx = event.getX() - downX;
                float dy = event.getY() - downY;
                if (!dragging && Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy) * 1.15f) {
                    dragging = true;
                    callback.onSwipeStart();
                    getParent().requestDisallowInterceptTouchEvent(true);
                    return true;
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                release();
                break;
            default:
                break;
        }
        return false;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                scroller.abortAnimation();
                downX = event.getX();
                downY = event.getY();
                track(event);
                return true;
            case MotionEvent.ACTION_MOVE:
                track(event);
                float dx = event.getX() - downX;
                if (!dragging && Math.abs(dx) > touchSlop
                        && Math.abs(dx) > Math.abs(event.getY() - downY) * 1.15f) {
                    dragging = true;
                    callback.onSwipeStart();
                }
                if (!dragging) {
                    return true;
                }
                int maxScroll = Math.max(0, contentWidth - getWidth());
                scrollTo(Math.max(0, Math.min(maxScroll, (int) (start[current] - dx))), 0);
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (dragging) {
                    settle();
                }
                release();
                return true;
            default:
                return true;
        }
    }

    private void settle() {
        int x = getScrollX();
        float velocity = 0f;
        if (tracker != null) {
            tracker.computeCurrentVelocity(1000, maxFling);
            velocity = tracker.getXVelocity();
        }
        // Snap to whichever page edge is closest; a fling wins over proximity.
        int best = current;
        int bestDistance = Integer.MAX_VALUE;
        for (int i = 0; i < COUNT; i++) {
            int distance = Math.abs(start[i] - x);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = i;
            }
        }
        if (Math.abs(velocity) > minFling) {
            for (int i = 0; i < COUNT; i++) {
                if (velocity < 0 && start[i] > x) {
                    best = i;
                    break;
                }
                if (velocity > 0 && start[i] < x) {
                    best = i;
                }
            }
        }
        current = best;
        int destination = start[best];
        int distance = destination - x;
        scroller.startScroll(x, 0, distance, 0,
                Math.min(320, 120 + Math.abs(distance) / 2));
        invalidate();
        callback.onSettled(current);
    }

    private void track(MotionEvent event) {
        if (tracker == null) {
            tracker = VelocityTracker.obtain();
        }
        tracker.addMovement(event);
    }

    private void release() {
        if (tracker != null) {
            tracker.recycle();
            tracker = null;
        }
        dragging = false;
    }

    @Override
    public void computeScroll() {
        if (scroller.computeScrollOffset()) {
            scrollTo(scroller.getCurrX(), 0);
            postInvalidateOnAnimation();
        }
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        // The effect lives on the conversation page itself: nothing extra is
        // drawn over the pager, so no band, no clipping, no z-order surprises.
        applyBlur(drawerProgress());
        super.dispatchDraw(canvas);
    }

    /** 0 when the conversation page is alone, 1 when the drawer is fully open. */
    private float drawerProgress() {
        if (width[0] <= 0) {
            return 0f;
        }
        return Math.max(0f, Math.min(1f, (width[0] - getScrollX()) / (float) width[0]));
    }

    private void applyBlur(float progress) {
        if (android.os.Build.VERSION.SDK_INT < 31) {
            return;
        }
        View content = getChildAt(1);
        if (content == null) {
            return;
        }
        if (Math.abs(progress - lastBlur) < 0.01f) {
            return;
        }
        lastBlur = progress;
        if (progress <= 0.01f) {
            content.setRenderEffect(null);
            return;
        }
        float radius = progress * 14f;
        android.graphics.RenderEffect blur =
                android.graphics.RenderEffect.createBlurEffect(
                        radius, radius, android.graphics.Shader.TileMode.CLAMP);
        int dim = (int) (progress * 120);
        android.graphics.RenderEffect shade =
                android.graphics.RenderEffect.createColorFilterEffect(
                        new android.graphics.PorterDuffColorFilter(
                                (dim << 24), android.graphics.PorterDuff.Mode.SRC_ATOP));
        content.setRenderEffect(android.graphics.RenderEffect.createChainEffect(blur, shade));
    }
}
