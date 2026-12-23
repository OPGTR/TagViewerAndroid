package dev.wander.android.opentagviewer.ui.maps;

import android.animation.ValueAnimator;
import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.os.Parcelable;
import android.util.AttributeSet;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.RelativeLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.dynamicanimation.animation.FloatPropertyCompat;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;

import dev.wander.android.opentagviewer.R;

/**
 * The map screen, whose lower part - tag cards and tab bar - can be pushed down out of the way and
 * pulled back up. Hidden, the top edge of the card stays with its handle.
 *
 * <p>The touches are taken here rather than on the cards because the cards are full of buttons and
 * sit in a row that scrolls sideways. A drag is claimed once it is more down than across; until
 * then buttons and row get everything as before.
 *
 * <p><b>There is one number, {@link #offset}</b>, and the finger and the spring both only ever move
 * that. So a panel caught in flight is carried on from where it is on the screen, at any time.
 * {@link #hidden} is where it is or is heading, and is settled the moment that is decided - never
 * when the movement ends, which with animations off or a second touch may not happen.
 */
public class SlidingPanelLayout extends RelativeLayout {
    private static final String STATE_SUPER = "super";
    private static final String STATE_HIDDEN = "panelHidden";
    /** What stays in sight when hidden, above the system's own bar. */
    private static final int PEEK_DP = 26;

    private static final FloatPropertyCompat<SlidingPanelLayout> OFFSET =
            new FloatPropertyCompat<SlidingPanelLayout>("panelOffset") {
                @Override
                public float getValue(final SlidingPanelLayout layout) {
                    return layout.offset;
                }

                @Override
                public void setValue(final SlidingPanelLayout layout, final float value) {
                    layout.moveTo(value);
                }
            };

    private final float dp;
    private final int slop;
    private final SpringAnimation spring;

    private View cards;
    private ViewGroup cardRow;
    private View tabs;
    private View buttons;
    private View overlay;

    private float offset;
    private boolean hidden;
    @Nullable private Runnable onMoved;

    @Nullable private VelocityTracker velocity;
    private int pointer = MotionEvent.INVALID_POINTER_ID;
    private float downX;
    private float downY;
    /** Added to the finger's height to give the offset it asks for: where it took hold. */
    private float hold;
    /** The finger is down on the panel, and nobody has claimed the gesture for something else. */
    private boolean watching;
    private boolean dragging;
    /** Caught in flight and let go again without moving is a tap, like any other. */
    private boolean moved;

    public SlidingPanelLayout(final Context context, @Nullable final AttributeSet attrs) {
        super(context, attrs);
        this.dp = context.getResources().getDisplayMetrics().density;
        this.slop = ViewConfiguration.get(context).getScaledTouchSlop();
        this.spring = new SpringAnimation(this, OFFSET);
        this.spring.setSpring(new SpringForce());
    }

    @Override
    protected void onFinishInflate() {
        super.onFinishInflate();
        this.cards = this.findViewById(R.id.tags_scrollable_area);
        this.cardRow = this.findViewById(R.id.tags_scroll_container);
        this.tabs = this.findViewById(R.id.findmy_tab_bar);
        this.buttons = this.findViewById(R.id.buttons_bottom_right);
        this.overlay = this.findViewById(R.id.two_factor_again_overlay);
    }

    /** Told every time the panel is somewhere else, for what is drawn to match its position. */
    public void setOnMoved(@Nullable final Runnable listener) {
        this.onMoved = listener;
    }

    public boolean isPanelHidden() {
        return this.hidden && this.travel() > 0;
    }

    /** How far the panel is from fully shown, in pixels. */
    public float panelOffset() {
        return this.offset;
    }

    public void togglePanel() {
        this.setPanelHidden(!this.hidden);
    }

    /** Send the panel away or bring it back, with no throw behind it and so no bounce. */
    public void setPanelHidden(final boolean hide) {
        this.settle(hide, 0);
    }

    /** How far down the panel goes. Nothing to pull it back by without a card, so then not at all. */
    private float travel() {
        if (this.cards == null || this.cards.getVisibility() != VISIBLE
                || this.cards.getHeight() == 0 || this.cardRow.getChildCount() == 0) {
            return 0;
        }
        int system = 0;
        final WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(this);
        if (insets != null) {
            // Above the strip where a swipe up belongs to the system, or pulling the panel back
            // would go to the home screen
            final Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.mandatorySystemGestures());
            system = bars.bottom;
        }
        return Math.max(0, this.getHeight() - system - PEEK_DP * this.dp - this.cards.getTop());
    }

    @Override
    protected void onLayout(final boolean changed, final int l, final int t, final int r, final int b) {
        super.onLayout(changed, l, t, r, b);
        // Cards come, go and change height with every refresh
        final float travel = this.travel();
        if (!this.dragging) {
            final float rest = this.hidden ? travel : 0;
            if (this.spring.isRunning()) {
                if (this.spring.getSpring().getFinalPosition() != rest) {
                    this.spring.animateToFinalPosition(rest);
                }
            } else {
                this.offset = rest;
            }
        }
        this.moveTo(this.offset);
        this.describe();
    }

    // ------------------------------------------------------------------ the finger

    @Override
    public boolean onInterceptTouchEvent(final MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                this.takeHold(event);
                // Caught in flight, or hidden with nothing on it to press: this touch is for the
                // panel from the start
                return this.watching && (this.dragging || this.hidden);
            case MotionEvent.ACTION_MOVE:
                return this.watching && this.track(event);
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                this.letGo();
                return false;
            default:
                return false;
        }
    }

    @Override
    public boolean onTouchEvent(final MotionEvent event) {
        if (!this.watching) {
            return false;
        }
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                return true;
            case MotionEvent.ACTION_MOVE:
                this.track(event);
                return true;
            case MotionEvent.ACTION_POINTER_UP:
                this.changeFinger(event);
                return true;
            case MotionEvent.ACTION_UP:
                this.release(event);
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (this.dragging) {
                    this.settle(this.hidden, 0);
                }
                this.letGo();
                return true;
            default:
                return true;
        }
    }

    private void takeHold(final MotionEvent event) {
        this.letGo();
        if (!this.isOnThePanel(event.getY())) {
            return;
        }
        this.watching = true;
        this.pointer = event.getPointerId(0);
        this.downX = event.getX();
        this.downY = event.getY();
        this.velocity = VelocityTracker.obtain();
        this.velocity.addMovement(event);
        if (this.spring.isRunning()) {
            this.spring.cancel();
            this.startDragging(event.getY());
        }
    }

    private boolean isOnThePanel(final float y) {
        return this.travel() > 0
                && (this.overlay == null || this.overlay.getVisibility() != VISIBLE)
                && y >= this.cards.getY() - (this.hidden ? 8 * this.dp : 0);
    }

    private void startDragging(final float y) {
        this.dragging = true;
        this.hold = PanelMotion.unfollow(this.offset, this.travel(), this.getHeight()) - y;
    }

    /** @return whether the gesture is the panel's */
    private boolean track(final MotionEvent event) {
        final int index = event.findPointerIndex(this.pointer);
        if (index < 0) {
            return this.dragging;
        }
        this.velocity.addMovement(event);
        final float y = event.getY(index);
        if (!this.dragging) {
            final float across = Math.abs(event.getX(index) - this.downX);
            final float down = Math.abs(y - this.downY);
            if (down <= this.slop || down <= across) {
                return false;
            }
            // From here and not from where the finger landed, or it would jump by the slop
            this.startDragging(y);
            this.getParent().requestDisallowInterceptTouchEvent(true);
        }
        this.moved |= Math.abs(y - this.downY) > this.slop;
        this.moveTo(PanelMotion.follow(y + this.hold, this.travel(), this.getHeight()));
        return true;
    }

    private void changeFinger(final MotionEvent event) {
        final int leaving = event.getActionIndex();
        if (event.getPointerId(leaving) != this.pointer) {
            return;
        }
        final int next = leaving == 0 ? 1 : 0;
        this.pointer = event.getPointerId(next);
        this.downX = event.getX(next);
        this.downY = event.getY(next);
        this.velocity.clear();
        if (this.dragging) {
            this.startDragging(this.downY);
        }
    }

    private void release(final MotionEvent event) {
        if (this.dragging && (this.moved || !this.hidden)) {
            this.velocity.addMovement(event);
            this.velocity.computeCurrentVelocity(1000);
            final float speed = this.velocity.getYVelocity(this.pointer);
            final boolean hide = PanelMotion.endsHidden(this.offset, speed, this.travel());
            if (hide != this.hidden) {
                this.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            }
            this.settle(hide, speed);
        } else if (this.hidden) {
            // A tap on what is left of it
            this.performClick();
        }
        this.letGo();
    }

    @Override
    public boolean performClick() {
        super.performClick();
        this.setPanelHidden(false);
        return true;
    }

    private void letGo() {
        this.watching = false;
        this.dragging = false;
        this.moved = false;
        this.pointer = MotionEvent.INVALID_POINTER_ID;
        if (this.velocity != null) {
            this.velocity.recycle();
            this.velocity = null;
        }
    }

    // ------------------------------------------------------------------ the movement

    private void settle(final boolean hide, final float speed) {
        this.hidden = hide;
        this.describe();
        final float rest = hide ? this.travel() : 0;
        if (!animationsAreOn()) {
            this.spring.cancel();
            this.moveTo(rest);
            return;
        }
        if (!this.spring.isRunning()) {
            if (this.offset == rest && speed == 0) {
                return;
            }
            // Carries on at the finger's own speed
            this.spring.setStartVelocity(speed);
        }
        this.spring.getSpring()
                .setStiffness(PanelMotion.stiffness(PanelMotion.RESPONSE))
                .setDampingRatio(Math.abs(speed) > PanelMotion.THROW_FROM * this.dp
                        ? PanelMotion.THROWN : PanelMotion.SMOOTH);
        this.spring.animateToFinalPosition(rest);
    }

    /** Settings, Accessibility, Remove animations: the panel is then simply elsewhere. */
    private static boolean animationsAreOn() {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.O || ValueAnimator.areAnimatorsEnabled();
    }

    private void moveTo(final float to) {
        this.offset = to;
        this.cards.setTranslationY(to);
        this.tabs.setTranslationY(to);
        this.buttons.setTranslationY(to);
        final float alpha = PanelMotion.contentAlpha(to, this.travel());
        for (int i = 0; i < this.cardRow.getChildCount(); i++) {
            final ViewGroup card = this.cardRow.getChildAt(i).findViewById(R.id.tag_item_container);
            for (int j = 0; card != null && j < card.getChildCount(); j++) {
                final View part = card.getChildAt(j);
                if (part.getId() != R.id.card_handle) {
                    part.setAlpha(alpha);
                }
            }
        }
        if (this.onMoved != null) {
            this.onMoved.run();
        }
    }

    /** What is out of sight is not read out either, and the handle says what it does. */
    private void describe() {
        final boolean away = this.isPanelHidden();
        final int reach = away
                ? IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS : IMPORTANT_FOR_ACCESSIBILITY_AUTO;
        this.tabs.setImportantForAccessibility(reach);
        for (int i = 0; i < this.cardRow.getChildCount(); i++) {
            final ViewGroup card = this.cardRow.getChildAt(i).findViewById(R.id.tag_item_container);
            for (int j = 0; card != null && j < card.getChildCount(); j++) {
                final View part = card.getChildAt(j);
                if (part.getId() == R.id.card_handle) {
                    part.setContentDescription(this.getContext().getString(
                            away ? R.string.panel_show : R.string.panel_hide));
                } else {
                    part.setImportantForAccessibility(reach);
                }
            }
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        this.spring.cancel();
        super.onDetachedFromWindow();
    }

    // ------------------------------------------------------------------ a rotation or a new theme

    @NonNull
    @Override
    protected Parcelable onSaveInstanceState() {
        final Bundle state = new Bundle();
        state.putParcelable(STATE_SUPER, super.onSaveInstanceState());
        state.putBoolean(STATE_HIDDEN, this.hidden);
        return state;
    }

    @Override
    protected void onRestoreInstanceState(final Parcelable state) {
        if (!(state instanceof Bundle)) {
            super.onRestoreInstanceState(state);
            return;
        }
        super.onRestoreInstanceState(((Bundle) state).getParcelable(STATE_SUPER));
        // The cards are not there yet; onLayout puts the panel away once they are
        this.hidden = ((Bundle) state).getBoolean(STATE_HIDDEN);
    }
}
