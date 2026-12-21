package dev.wander.android.opentagviewer.ble;

import java.util.Random;

/**
 * A person searching a room for a tag, simulated well enough to judge {@link TagLocator} by:
 *
 * <ul>
 *   <li>the tag's real strength at one metre and the room's real path loss are drawn per search,
 *   not the values the locator assumes;</li>
 *   <li>readings carry indoor fading (several dB), occasional reflections far off the model, and
 *   the body's shadow;</li>
 *   <li>the person's steps are not the length the locator assumes, and the gyroscope's heading
 *   drifts slowly and jitters per step;</li>
 *   <li>an AirTag is heard about every two seconds, and not every time; a connection reads it
 *   four times a second.</li>
 * </ul>
 *
 * <p>Closed loop: once the screen shows an arrow, the person walks where it points, with the
 * imprecision of a person; before that they wander, changing direction every few steps, as the
 * screen asks. Success is ending up within reach of the tag.
 */
final class SearchSimulation {

    static final class Outcome {
        boolean found;
        int steps;
        double finalBearingErrorDeg = Double.NaN;
        double finalDistanceErrorM = Double.NaN;
        boolean finalWasGood;
        int goodSteps;
        int goodWrongSteps;
        int roughSteps;
        int roughWrongSteps;
    }


    final Random world;
    final boolean connected;
    final double tagX;
    final double tagY;
    final double trueRef;
    final double trueLoss;

    SearchSimulation(final long seed, final boolean connected, final double distanceM) {
        this.world = new Random(seed);
        this.connected = connected;
        final double angle = this.world.nextDouble() * 2 * Math.PI;
        this.tagX = distanceM * Math.sin(angle);
        this.tagY = distanceM * Math.cos(angle);
        this.trueRef = -66 + 14 * this.world.nextDouble();      // -66 .. -52 dBm
        this.trueLoss = 1.9 + 0.8 * this.world.nextDouble();    // 1.9 .. 2.7
    }

    int rssiAt(final double px, final double py, final double facingDeg) {
        final double dx = this.tagX - px;
        final double dy = this.tagY - py;
        final double d = Math.max(0.2, Math.hypot(dx, dy));
        double r = this.trueRef - 10 * this.trueLoss * Math.log10(d);
        final double rel = Math.atan2(dx, dy) - Math.toRadians(facingDeg);
        r -= 5.0 * (1 - Math.cos(rel)) / 2;
        r += 5.0 * this.world.nextGaussian();
        if (this.world.nextDouble() < 0.06) {
            r += (this.world.nextBoolean() ? 1 : -1) * (10 + 10 * this.world.nextDouble());
        }
        return (int) Math.round(Math.min(-20, r));
    }

    Outcome run(final TagLocator locator, final int maxSteps) {
        final Outcome outcome = new Outcome();
        double px = 0;
        double py = 0;
        // True walking direction, and the gyroscope's idea of it (offset by a slow drift).
        double facing = this.world.nextDouble() * 360;
        double drift = 0;
        final double driftPerStep = (this.world.nextDouble() - 0.5) * 0.06;
        final double trueStep = 0.58 + 0.16 * this.world.nextDouble();
        double clock = 0;
        double nextAdvert = 0;
        int wanderLeft = 7 + this.world.nextInt(4);

        // A few seconds standing still at the start, reading before moving: as a person does.
        for (int t = 0; t < 4; t++) {
            this.listen(locator, px, py, facing, facing + drift, clock, clock + 1.0, nextAdvert);
            nextAdvert = this.nextAdvertAfter(clock + 1.0, nextAdvert);
            clock += 1.0;
        }

        for (int step = 1; step <= maxSteps; step++) {
            final TagLocator.Estimate e = locator.estimate();
            if (e.quality != TagLocator.Quality.NONE) {
                final double truth = Math.toDegrees(Math.atan2(this.tagX - px, this.tagY - py)) + drift;
                final boolean wrong = Math.abs(TagLocator.difference(truth, e.bearingDeg)) > 60;
                final boolean far = Math.hypot(this.tagX - px, this.tagY - py) > 2.5;
                if (!far) {
                    // close range: the "here" display takes over; bearing errors matter less
                } else if (e.quality == TagLocator.Quality.GOOD) {
                    outcome.goodSteps++;
                    if (wrong) outcome.goodWrongSteps++;
                } else {
                    outcome.roughSteps++;
                    if (wrong) outcome.roughWrongSteps++;
                }
                // Follow the arrow: its bearing is in the gyroscope's frame, so the true direction
                // walked is that minus the drift, plus a person's aim.
                facing = e.bearingDeg - drift + 12 * this.world.nextGaussian();
            } else if (--wanderLeft <= 0) {
                facing += (this.world.nextBoolean() ? 1 : -1) * (60 + 60 * this.world.nextDouble());
                wanderLeft = 7 + this.world.nextInt(4);
            }
            px += trueStep * Math.sin(Math.toRadians(facing));
            py += trueStep * Math.cos(Math.toRadians(facing));
            drift += driftPerStep;
            final double sensed = facing + drift + 3 * this.world.nextGaussian();
            locator.step(sensed, 0.65);

            final double dt = 0.7;
            this.listen(locator, px, py, facing, sensed, clock, clock + dt, nextAdvert);
            nextAdvert = this.nextAdvertAfter(clock + dt, nextAdvert);
            clock += dt;

            if (Math.hypot(this.tagX - px, this.tagY - py) < 1.2) {
                outcome.found = true;
                outcome.steps = step;
                return outcome;
            }
        }
        outcome.steps = maxSteps;
        final TagLocator.Estimate e = locator.estimate();
        outcome.finalWasGood = e.quality == TagLocator.Quality.GOOD;
        final double trueBearing = Math.toDegrees(Math.atan2(this.tagX - px, this.tagY - py)) + drift;
        if (!Double.isNaN(e.bearingDeg)) {
            outcome.finalBearingErrorDeg = Math.abs(TagLocator.difference(trueBearing, e.bearingDeg));
        }
        outcome.finalDistanceErrorM = Math.abs(e.distanceM - Math.hypot(this.tagX - px, this.tagY - py));
        return outcome;
    }

    private double nextAdvertAfter(final double until, final double next) {
        double n = next;
        while (n < until) {
            n += 2.0;
        }
        return n;
    }

    private void listen(final TagLocator locator, final double px, final double py, final double facing,
                        final double sensed, final double from, final double to, final double nextAdvert) {
        if (this.connected) {
            for (double t = from; t < to; t += 0.25) {
                locator.observe(sensed, this.rssiAt(px, py, facing), TagLocator.CONNECTED_WEIGHT);
            }
        } else if (nextAdvert >= from && nextAdvert < to && this.world.nextDouble() < 0.85) {
            locator.observe(sensed, this.rssiAt(px, py, facing), 1.0);
        }
    }

    /** One open-loop walk: an L of two legs, then where does the locator think the tag is? */
    double[] lWalk(final TagLocator locator, final boolean useShadow) {
        double px = 0;
        double py = 0;
        double facing = 0;
        for (int leg = 0; leg < 2; leg++) {
            for (int s = 0; s < 8; s++) {
                px += 0.65 * Math.sin(Math.toRadians(facing));
                py += 0.65 * Math.cos(Math.toRadians(facing));
                locator.step(facing, 0.65);
                if (s % 2 == 0 && this.world.nextDouble() < 0.85) {
                    locator.observe(useShadow ? facing : Double.NaN, this.rssiAt(px, py, facing), 1.0);
                }
            }
            facing += 90;
        }
        final TagLocator.Estimate e = locator.estimate();
        final double trueBearing = Math.toDegrees(Math.atan2(this.tagX - px, this.tagY - py));
        final double trueDistance = Math.hypot(this.tagX - px, this.tagY - py);
        return new double[] {
                Double.isNaN(e.bearingDeg) ? Double.NaN : Math.abs(TagLocator.difference(trueBearing, e.bearingDeg)),
                Math.abs(e.distanceM - trueDistance) / trueDistance,
                e.quality.ordinal(),
        };
    }
}
