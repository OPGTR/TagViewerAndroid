package dev.wander.android.opentagviewer.ui.maps;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Build;
import android.os.Bundle;
import android.os.Parcelable;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.AlphaAnimation;
import android.view.animation.Animation;
import android.widget.RelativeLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.dynamicanimation.animation.FloatPropertyCompat;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;

import dev.wander.android.opentagviewer.R;
import dev.wander.android.opentagviewer.ui.glass.GlassBlob;
import dev.wander.android.opentagviewer.ui.glass.GlassDrawable;

/**
 * The map screen, whose tag cards can be pushed down out of the way and pulled back up. The tab bar
 * stays: the card closes up into a bubble that the bar takes in, and its Devices and Items tabs let
 * it out again ({@link BubbleShape}).
 *
 * <p>The touches are taken here rather than on the cards because the cards are full of buttons and
 * sit in a row that scrolls sideways. A drag that starts on the cards or on the tab bar is claimed
 * once it is more down than across; until then buttons, tabs and row get everything as before.
 *
 * <p><b>There is one number, {@link #offset}</b>, and the finger and the spring both only ever move
 * that. So a panel caught in flight is carried on from where it is on the screen, at any time.
 * {@link #hidden} is where it is or is heading, and is settled the moment that is decided - never
 * when the movement ends, which with animations off or a second touch may not happen.
 *
 * <p><b>Everything on the way is drawn from that number too</b>, in {@link #render}: the glass of the
 * card and of the bar is handed to a {@link GlassBlob} that draws them as one, and handed back at
 * either end. Each call sets all of it, so there is no state in between to be left behind by a
 * movement that was cut short.
 */
public class SlidingPanelLayout extends RelativeLayout {
    private static final String STATE_SUPER = "super";
    private static final String STATE_HIDDEN = "panelHidden";
    private static final long SWAP_MS = 180;
    /** Of the card, in dp: the same as its glass is given in MapsActivity. */
    public static final int CARD_RADIUS = 28;
    /** Longer since the last move than this, and it says nothing about speed. */
    private static final long LONGEST_FRAME_MS = 100;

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

    private static final FloatPropertyCompat<SlidingPanelLayout> WOBBLE =
            new FloatPropertyCompat<SlidingPanelLayout>("barWobble") {
                @Override
                public float getValue(final SlidingPanelLayout layout) {
                    return layout.wobble;
                }

                @Override
                public void setValue(final SlidingPanelLayout layout, final float value) {
                    layout.wobble = value;
                    layout.render();
                }
            };

    private static final FloatPropertyCompat<SlidingPanelLayout> TAB_SHIFT =
            new FloatPropertyCompat<SlidingPanelLayout>("tabShift") {
                @Override
                public float getValue(final SlidingPanelLayout layout) {
                    return layout.tabShift;
                }

                @Override
                public void setValue(final SlidingPanelLayout layout, final float value) {
                    layout.tabShift = value;
                    layout.render();
                }
            };

    private final float dp;
    private final int slop;
    private final SpringAnimation spring;
    private final SpringAnimation wobbling;
    private final SpringAnimation changingTab;

    private View cards;
    private ViewGroup cardRow;
    private View tabs;
    private View buttons;
    private View overlay;
    private GlassBlob blob;
    /** The tab the bubble goes to and comes from. */
    @Nullable private View openTab;

    private float offset;
    /** When {@link #offset} last changed, for the speed the bubble meets the bar at. */
    private long movedAt;
    private float wobble;
    /** How far the bubble still is from the tab it now belongs to, after a change of tab in flight. */
    private float tabShift;
    /** The card whose looks are being changed on the way. */
    @Nullable private View dressed;
    private boolean hidden;
    /** Told to open while other cards were being put in the row: how far it has to come is not known yet. */
    private boolean opensOnceLaidOut;
    @Nullable private Runnable onMoved;
    @Nullable private Runnable onDecided;

    @Nullable private VelocityTracker velocity;
    private int pointer = MotionEvent.INVALID_POINTER_ID;
    private float downX;
    private float downY;
    /** Added to the finger's height to give the offset it asks for: where it took hold. */
    private float hold;
    /** The finger is down on the panel, and nobody has claimed the gesture for something else. */
    private boolean watching;
    private boolean dragging;

    private final BubbleShape shape;
    private final BubbleShape.Box shown = new BubbleShape.Box();
    private final BubbleShape.Box bar = new BubbleShape.Box();
    private final Rect rect = new Rect();
    private final RectF cardBox = new RectF();
    private final RectF barBox = new RectF();
    private final RectF light = new RectF();

    public SlidingPanelLayout(final Context context, @Nullable final AttributeSet attrs) {
        super(context, attrs);
        this.dp = context.getResources().getDisplayMetrics().density;
        this.slop = ViewConfiguration.get(context).getScaledTouchSlop();
        this.spring = new SpringAnimation(this, OFFSET);
        this.spring.setSpring(new SpringForce());
        this.wobbling = new SpringAnimation(this, WOBBLE);
        this.wobbling.setSpring(new SpringForce(0)
                .setStiffness(PanelMotion.stiffness(PanelMotion.RESPONSE_WOBBLE))
                .setDampingRatio(PanelMotion.DAMPING_WOBBLE));
        this.changingTab = new SpringAnimation(this, TAB_SHIFT);
        this.changingTab.setSpring(new SpringForce(0)
                .setStiffness(PanelMotion.stiffness(PanelMotion.RESPONSE_WOBBLE))
                .setDampingRatio(1));
        this.shape = new BubbleShape(this.dp);
    }

    @Override
    protected void onFinishInflate() {
        super.onFinishInflate();
        this.cards = this.findViewById(R.id.tags_scrollable_area);
        this.cardRow = this.findViewById(R.id.tags_scroll_container);
        this.tabs = this.findViewById(R.id.findmy_tab_bar);
        this.buttons = this.findViewById(R.id.buttons_bottom_right);
        this.overlay = this.findViewById(R.id.two_factor_again_overlay);
        this.blob = this.findViewById(R.id.panel_blob);
    }

    /** Told every time the panel is somewhere else, for what is drawn to match its position. */
    public void setOnMoved(@Nullable final Runnable listener) {
        this.onMoved = listener;
    }

    /** Told when the panel is sent away or brought back, and when its cards come or go. */
    public void setOnDecided(@Nullable final Runnable listener) {
        this.onDecided = listener;
    }

    /** Which tab the cards belong to, and so where their bubble goes to and comes from. */
    public void setOpenTab(@Nullable final View tab) {
        if (tab == this.openTab) {
            return;
        }
        if (this.openTab != null) {
            this.openTab.setTranslationY(0);
        }
        final boolean inFlight = this.openTab != null && tab != null && this.isOnItsWay();
        final float shift = inFlight
                ? this.middleOf(this.openTab) + this.tabShift - this.middleOf(tab) : 0;
        this.openTab = tab;
        this.changingTab.cancel();
        this.tabShift = shift;
        if (inFlight && animationsAreOn()) {
            this.changingTab.start();
        } else {
            this.tabShift = 0;
        }
        this.render();
    }

    public boolean isPanelHidden() {
        return this.hidden && this.travel() > 0;
    }

    /** How far the panel is from fully shown, in pixels. */
    public float panelOffset() {
        return this.offset;
    }

    /** Send the panel away or bring it back, with no throw behind it and so no bounce. */
    public void setPanelHidden(final boolean hide) {
        this.settle(hide, 0);
    }

    /** Other cards are in the row now: they appear in place rather than snapping in. */
    public void cardsSwapped() {
        if (this.isPanelHidden() || !animationsAreOn()) {
            return;
        }
        // Played over the row and not set on it, so the row is as it should be whatever becomes
        // of the animation
        final Animation fade = new AlphaAnimation(0, 1);
        fade.setDuration(SWAP_MS);
        this.cards.startAnimation(fade);
    }

    /**
     * How far down the panel goes: until the top of the card is at the top of the bar, which has
     * taken it in by then. Without a card there is nothing to move.
     */
    private float travel() {
        if (this.cards == null || this.cards.getVisibility() != VISIBLE
                || this.cards.getHeight() == 0 || this.cardRow.getChildCount() == 0) {
            return 0;
        }
        return Math.max(0, this.tabs.getTop() - this.cards.getTop());
    }

    /** Neither up nor away. */
    private boolean isOnItsWay() {
        return this.offset > 0 && this.offset < this.travel();
    }

    @Override
    protected void onLayout(final boolean changed, final int l, final int t, final int r, final int b) {
        super.onLayout(changed, l, t, r, b);
        // Cards come, go and change height with every refresh
        final float travel = this.travel();
        if (this.opensOnceLaidOut) {
            this.opensOnceLaidOut = false;
            this.offset = travel;
            this.goToRest(0);
        } else if (!this.dragging) {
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
                // Caught in flight: this touch is for the panel from the start
                return this.dragging;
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
        // On a card. The tab bar does not move, so there it may still be a tap on a tab.
        if (this.spring.isRunning() && event.getY() < this.tabs.getTop()) {
            this.startDragging(event.getY());
        }
    }

    private boolean isOnThePanel(final float y) {
        return this.travel() > 0
                && (this.overlay == null || this.overlay.getVisibility() != VISIBLE)
                && y >= Math.min(this.cards.getY(), this.tabs.getTop());
    }

    private void startDragging(final float y) {
        this.dragging = true;
        this.spring.cancel();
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
        if (this.dragging) {
            this.velocity.addMovement(event);
            this.velocity.computeCurrentVelocity(1000);
            final float speed = this.velocity.getYVelocity(this.pointer);
            final boolean hide = PanelMotion.endsHidden(this.offset, speed, this.travel());
            if (hide != this.hidden) {
                this.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            }
            this.settle(hide, speed);
        }
        this.letGo();
    }

    private void letGo() {
        this.watching = false;
        this.dragging = false;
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
        // From inside the bar, and the cards are not laid out: they may be of another height, or
        // the first there are. Starting now would begin somewhere on the way
        this.opensOnceLaidOut = !hide && this.isLayoutRequested()
                && !this.spring.isRunning() && this.offset >= this.travel() && animationsAreOn();
        if (!this.opensOnceLaidOut) {
            this.goToRest(speed);
        }
    }

    /** To wherever {@link #hidden} says. */
    private void goToRest(final float speed) {
        final float rest = this.hidden ? this.travel() : 0;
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
                .setStiffness(PanelMotion.stiffness(this.hidden
                        ? PanelMotion.RESPONSE_CLOSING : PanelMotion.RESPONSE_OPENING))
                .setDampingRatio(this.hidden
                        ? PanelMotion.DAMPING_CLOSING : PanelMotion.DAMPING_OPENING);
        this.spring.animateToFinalPosition(rest);
    }

    /** Settings, Accessibility, Remove animations: the panel is then simply elsewhere. */
    private static boolean animationsAreOn() {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.O || ValueAnimator.areAnimatorsEnabled();
    }

    private void moveTo(final float to) {
        final float from = this.offset;
        final long now = SystemClock.uptimeMillis();
        this.offset = to;
        this.meetTheBar(from, to, now - this.movedAt);
        this.movedAt = now;
        this.render();
        // Rides on the cards until it is just above the tab bar, and waits there
        this.buttons.setTranslationY(Math.min(to, this.tabs.getTop() - this.cards.getTop()));
        if (this.onMoved != null) {
            this.onMoved.run();
        }
    }

    /** The bar gives when it takes the bubble in, and springs back when it lets it go. */
    private void meetTheBar(final float from, final float to, final long took) {
        final float at = this.travel() * BubbleShape.SWALLOWED_AT;
        final boolean in = from < at && to >= at;
        final boolean off = from >= at && to < at && !this.dragging;
        if (at <= 0 || !(in || off) || took <= 0 || took > LONGEST_FRAME_MS || !animationsAreOn()) {
            return;
        }
        final float kick = PanelMotion.kick((to - from) / this.dp * 1000 / took) * this.dp;
        this.wobbling.cancel();
        this.wobbling.setStartVelocity(in ? kick : -.7f * kick);
        this.wobbling.start();
    }

    // ------------------------------------------------------------------ what it looks like there

    /** Puts everything where {@link #offset} says, whatever it was before. */
    private void render() {
        final float travel = this.travel();
        final View card = this.isOnItsWay() ? this.middleCard() : null;
        if (this.dressed != null && this.dressed != card) {
            this.undress(this.dressed);
        }
        this.dressed = card;
        // Once the bar has it there is nothing left of it to see, and out of the way it cannot
        // be touched through the bar either
        this.cards.setTranslationY(travel > 0 && this.offset >= travel
                ? this.getHeight() - this.cards.getTop() : this.offset);

        this.blob.clear();
        this.place(this.tabs, this.bar);
        if (card != null) {
            this.dress(card, travel);
        } else {
            this.fadeTheOthers(null, 1);
            if (this.openTab != null) {
                this.openTab.setTranslationY(0);
            }
            if (this.wobble != 0) {
                this.shape.at(this.bar, this.bar, 0, 0, this.wobble, 0, 0);
                toRect(this.shape.bar, this.barBox);
                this.blob.addRoundRect(this.barBox, this.shape.bar.r, this.barBox);
            }
        }
        GlassDrawable.lend(this.tabs, this.blob.isDrawing());
    }

    private void dress(final View card, final float travel) {
        final View panel = card.findViewById(R.id.tag_item_container);
        final View icon = card.findViewById(R.id.tag_icon);
        this.place(panel, this.shown);
        this.shown.r = CARD_RADIUS * this.dp;
        this.rect.set(0, 0, icon.getWidth(), icon.getHeight());
        ((ViewGroup) panel).offsetDescendantRectToMyCoords(icon, this.rect);
        final float iconAtX = this.rect.exactCenterX();
        final float iconAtY = this.rect.exactCenterY();
        final BubbleShape s = this.shape;
        s.at(this.shown, this.bar, this.offset, this.middleOf(this.openTab) + this.tabShift, this.wobble,
                iconAtX, iconAtY);

        toRect(s.card, this.cardBox);
        toRect(s.bar, this.barBox);
        this.light.set(this.cardBox);
        this.light.union(this.barBox);
        if (s.joined) {
            this.blob.addOutline(s.outline(), this.light);
        } else {
            this.blob.addRoundRect(this.cardBox, s.card.r, between(this.cardBox, this.light, s.litAsOne));
            this.blob.addRoundRect(this.barBox, s.bar.r, between(this.barBox, this.light, s.litAsOne));
        }
        this.blob.setIcon(icon, s.iconX, s.iconY, s.iconScale, s.icon);

        GlassDrawable.lend(panel, true);
        icon.setAlpha(0);
        panel.setAlpha(s.content);
        panel.setPivotX(panel.getWidth() / 2f);
        panel.setPivotY(0);
        panel.setScaleX(s.scale);
        panel.setScaleY(s.scale);
        panel.setTranslationX(s.card.middle() - this.shown.middle());
        this.fadeTheOthers(card, 1 - BubbleShape.ease(0, .22f, this.offset / travel));
        if (this.openTab != null) {
            this.openTab.setTranslationY(-s.lift);
        }
    }

    private void undress(final View card) {
        final View panel = card.findViewById(R.id.tag_item_container);
        GlassDrawable.lend(panel, false);
        card.findViewById(R.id.tag_icon).setAlpha(1);
        panel.setAlpha(1);
        panel.setScaleX(1);
        panel.setScaleY(1);
        panel.setTranslationX(0);
    }

    private void fadeTheOthers(@Nullable final View but, final float alpha) {
        for (int i = 0; i < this.cardRow.getChildCount(); i++) {
            final View card = this.cardRow.getChildAt(i);
            card.setAlpha(card == but ? 1 : alpha);
        }
    }

    /** The one that becomes the bubble: the nearest to the middle of those in the row. */
    @Nullable
    private View middleCard() {
        View nearest = null;
        float least = Float.MAX_VALUE;
        for (int i = 0; i < this.cardRow.getChildCount(); i++) {
            final View card = this.cardRow.getChildAt(i);
            // Just put in the row, it has no size yet
            if (card.getVisibility() == VISIBLE && card.getWidth() > 0) {
                final float off = Math.abs(this.middleOf(card) - this.getWidth() / 2f);
                if (off < least) {
                    least = off;
                    nearest = card;
                }
            }
        }
        return nearest;
    }

    /** Where a view was laid out in this one, scrolled but not moved. */
    private void place(final View view, final BubbleShape.Box box) {
        this.rect.set(0, 0, view.getWidth(), view.getHeight());
        this.offsetDescendantRectToMyCoords(view, this.rect);
        // Along the middle of the rim, as GlassDrawable has it
        box.set(this.rect.left + this.dp / 2, this.rect.top + this.dp / 2,
                this.rect.width() - this.dp, this.rect.height() - this.dp, Float.MAX_VALUE);
    }

    private float middleOf(@Nullable final View view) {
        if (view == null) {
            return this.getWidth() / 2f;
        }
        this.rect.set(0, 0, view.getWidth(), view.getHeight());
        this.offsetDescendantRectToMyCoords(view, this.rect);
        return this.rect.exactCenterX();
    }

    private static void toRect(final BubbleShape.Box box, final RectF out) {
        out.set(box.x, box.y, box.x + box.w, box.y + box.h);
    }

    private static RectF between(final RectF a, final RectF b, final float t) {
        return new RectF(BubbleShape.mix(a.left, b.left, t), BubbleShape.mix(a.top, b.top, t),
                BubbleShape.mix(a.right, b.right, t), BubbleShape.mix(a.bottom, b.bottom, t));
    }

    /** What is out of sight is not read out either. */
    private void describe() {
        this.cards.setImportantForAccessibility(this.isPanelHidden()
                ? IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS : IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        if (this.onDecided != null) {
            this.onDecided.run();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        this.spring.cancel();
        this.wobbling.cancel();
        this.wobble = 0;
        this.changingTab.cancel();
        this.tabShift = 0;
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
