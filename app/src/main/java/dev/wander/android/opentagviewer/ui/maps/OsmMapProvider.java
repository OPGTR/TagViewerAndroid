package dev.wander.android.opentagviewer.ui.maps;

import static android.content.res.Configuration.UI_MODE_NIGHT_MASK;
import static android.content.res.Configuration.UI_MODE_NIGHT_YES;

import android.app.Activity;
import org.osmdroid.views.overlay.Polygon;
import android.graphics.Paint;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.drawable.BitmapDrawable;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;

import java.io.File;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.osmdroid.api.IMapController;
import org.osmdroid.events.MapEventsReceiver;
import org.osmdroid.tileprovider.tilesource.TileSourceFactory;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.CopyrightOverlay;
import org.osmdroid.views.overlay.MapEventsOverlay;
import org.osmdroid.views.overlay.Marker;
import org.osmdroid.views.overlay.Polyline;
import org.osmdroid.views.overlay.compass.CompassOverlay;
import org.osmdroid.views.overlay.compass.InternalCompassOrientationProvider;
import org.osmdroid.views.overlay.gestures.RotationGestureOverlay;
import org.osmdroid.views.overlay.mylocation.GpsMyLocationProvider;
import org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay;
import org.osmdroid.config.Configuration;
import org.osmdroid.views.CustomZoomButtonsController;

/**
 * OpenStreetMap provider, via osmdroid.
 *
 * <p>No API key and no account with anyone -- the reason this exists at all is that the other
 * two providers both need one. Unlike {@link AMapProvider}, the SDK is a normal compile-time
 * dependency: osmdroid carries no licensing reason to load it reflectively, so this class calls
 * it directly.
 *
 * <p><b>Coordinates are WGS84 throughout, with no conversion step.</b> {@link AMapProvider}
 * converts every point through {@link CoordinateConverter} because AMap's tiles are drawn on
 * China's GCJ02 offset grid; OSM's are not offset at all, so a point handed to this class is a
 * point drawn on the map, unchanged.
 *
 * <p><b>Always Mapnik's tiles, recoloured here for the dark map.</b> CartoDB's Dark Matter basemap
 * was tried first as a real dark style, but it now demands an API key, which is what this provider
 * exists to avoid. A ColorMatrix filter is the usual workaround and draws roads darker than the
 * land; {@link DarkOsmTiles} recolours each tile through a curve instead.
 */
public class OsmMapProvider implements IMapProvider {
    private static final String TAG = OsmMapProvider.class.getSimpleName();

    private Activity activity;
    private MapView mapView;
    private IMapController controller;

    private final Map<String, Marker> markers = new HashMap<>();
    private final Map<String, Float> markerZIndices = new HashMap<>();
    private final Map<String, Polyline> polylines = new HashMap<>();

    private OnMapClickListener onMapClickListener;
    private OnMarkerClickListener onMarkerClickListener;

    private MapStyle currentMapStyle = MapStyle.FOLLOW_SYSTEM;
    private CopyrightOverlay copyrightOverlay;
    private MyLocationNewOverlay myLocationOverlay;
    private RotationGestureOverlay rotationGestureOverlay;
    private CompassOverlay compassOverlay;

    @Override
    public void initialize(Activity activity, int containerViewId, OnMapReadyCallback callback) {
        this.activity = activity;

        // Required by OSM's tile usage policy (https://operations.osmfoundation.org/policies/tiles/):
        // a User-Agent that identifies the app, and a place on disk for the tile cache rather
        // than re-fetching what was already drawn a moment ago.
        Configuration.getInstance().setUserAgentValue(activity.getPackageName());
        File cacheDir = new File(activity.getCacheDir(), "osmdroid");
        Configuration.getInstance().setOsmdroidBasePath(cacheDir);
        Configuration.getInstance().setOsmdroidTileCache(new File(cacheDir, "tiles"));

        this.mapView = new MapView(activity);
        this.mapView.setTileSource(TileSourceFactory.MAPNIK);
        this.mapView.setMultiTouchControls(true);

        // **osmdroid draws its own +/- buttons, and this app has no room for them.** They sit at
        // the bottom of the map, which is where the tag cards are, so they render underneath the
        // cards - visible, overlapping, and not reachable to tap. Google and AMap are configured
        // without their equivalents too, so turning these off is what makes the providers agree.
        this.mapView.getZoomController().setVisibility(
                CustomZoomButtonsController.Visibility.NEVER);
        this.controller = this.mapView.getController();

        this.copyrightOverlay = new CopyrightOverlay(activity);
        this.mapView.getOverlays().add(this.copyrightOverlay);

        MapEventsReceiver receiver = new MapEventsReceiver() {
            @Override
            public boolean singleTapConfirmedHelper(GeoPoint p) {
                if (OsmMapProvider.this.onMapClickListener != null) {
                    OsmMapProvider.this.onMapClickListener.onMapClick(p.getLatitude(), p.getLongitude());
                    return true;
                }
                return false;
            }

            @Override
            public boolean longPressHelper(GeoPoint p) {
                return false;
            }
        };
        // Added first (bottom of the draw order) so a tap only reaches it once every marker
        // added afterwards has had a chance to consume that tap instead - osmdroid dispatches
        // touch events from the topmost overlay down.
        this.mapView.getOverlays().add(0, new MapEventsOverlay(receiver));

        ViewGroup container = activity.findViewById(containerViewId);
        if (container != null) {
            ViewGroup.LayoutParams layoutParams = new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT);
            container.addView(this.mapView, layoutParams);
        } else {
            Log.e(TAG, "Container view not found for id: " + containerViewId);
        }

        this.setMapStyle(this.currentMapStyle);

        if (callback != null) {
            callback.onMapReady(this);
        }
    }

    @Override
    public void setMapStyle(MapStyle mapStyle) {
        this.currentMapStyle = mapStyle == null ? MapStyle.FOLLOW_SYSTEM : mapStyle;
        if (this.mapView == null) return;

        final boolean dark = this.shouldBeDark();
        // Only on a change: setting a source empties the tile cache, and this runs on every resume
        if (this.shownDark == null || this.shownDark != dark) {
            this.shownDark = dark;
            this.mapView.setTileSource(dark ? new DarkOsmTiles() : TileSourceFactory.MAPNIK);
            // What shows while a tile loads
            this.mapView.getOverlayManager().getTilesOverlay().setLoadingBackgroundColor(
                    dark ? LOADING_DARK : LOADING_LIGHT);
            this.mapView.getOverlayManager().getTilesOverlay().setLoadingLineColor(
                    dark ? LOADING_DARK : LOADING_LIGHT);
        }
        if (this.copyrightOverlay != null) {
            this.copyrightOverlay.setCopyrightNotice("© OpenStreetMap contributors");
            this.copyrightOverlay.setTextColor(dark ? 0x99FFFFFF : 0x99000000);
            this.copyrightOverlay.setAlignRight(false);
        }
        this.mapView.invalidate();
    }

    private static final int LOADING_DARK = 0xFF15161B;
    private static final int LOADING_LIGHT = 0xFFF2EFE9;

    /** Which tiles are up, or null before the first. */
    private Boolean shownDark;

    private boolean shouldBeDark() {
        if (this.currentMapStyle != MapStyle.FOLLOW_SYSTEM) {
            return this.currentMapStyle == MapStyle.DARK;
        }
        return (this.activity.getResources().getConfiguration().uiMode
                & UI_MODE_NIGHT_MASK) == UI_MODE_NIGHT_YES;
    }

    private Polygon accuracyCircle;

    @Override
    public void showAccuracyCircle(final double latitude, final double longitude,
                                   final double radiusMetres, final int fill, final int stroke) {
        if (this.mapView == null) return;
        if (this.accuracyCircle != null) {
            this.mapView.getOverlays().remove(this.accuracyCircle);
            this.accuracyCircle = null;
        }
        if (radiusMetres > 0) {
            final Polygon circle = new Polygon();
            circle.setPoints(Polygon.pointsAsCircle(new GeoPoint(latitude, longitude), radiusMetres));
            circle.getFillPaint().setColor(fill);
            circle.getOutlinePaint().setColor(stroke);
            circle.getOutlinePaint().setStrokeWidth(
                    this.activity.getResources().getDisplayMetrics().density);
            circle.setInfoWindow(null);
            // Not a button: a tap on it belongs to the map underneath
            circle.setOnClickListener((polygon, view, position) -> false);
            this.accuracyCircle = circle;
            // Under everything but the tap catcher, which was put at the bottom
            this.mapView.getOverlays().add(1, circle);
        }
        this.mapView.invalidate();
    }

    @Override
    public View getBackdropView() {
        return this.mapView;
    }

    @Override
    public String addMarker(MapMarker marker) {
        if (this.mapView == null) {
            Log.w(TAG, "Map is not ready yet, cannot add marker");
            return marker.getId();
        }

        Marker osmMarker = new Marker(this.mapView);
        osmMarker.setPosition(new GeoPoint(marker.getLatitude(), marker.getLongitude()));
        osmMarker.setAnchor(Marker.ANCHOR_CENTER, marker.getAnchorY());
        if (marker.getTitle() != null) {
            osmMarker.setTitle(marker.getTitle());
        }
        if (marker.getSnippet() != null) {
            osmMarker.setSnippet(marker.getSnippet());
        }
        if (marker.getIconBitmap() != null) {
            osmMarker.setIcon(new BitmapDrawable(this.activity.getResources(), marker.getIconBitmap()));
        }
        osmMarker.setAlpha(marker.getAlpha());

        final String markerId = marker.getId();
        osmMarker.setOnMarkerClickListener((clickedMarker, mapView) -> {
            if (this.onMarkerClickListener != null) {
                return this.onMarkerClickListener.onMarkerClick(markerId);
            }
            return false;
        });

        this.markers.put(markerId, osmMarker);
        this.markerZIndices.put(markerId, marker.getZIndex());
        this.mapView.getOverlays().add(osmMarker);
        this.reorderMarkersByZIndex();

        return markerId;
    }

    @Override
    public void removeMarker(String markerId) {
        Marker marker = this.markers.remove(markerId);
        this.markerZIndices.remove(markerId);
        if (marker != null && this.mapView != null) {
            this.mapView.getOverlays().remove(marker);
            this.mapView.invalidate();
        }
    }

    @Override
    public void setMarkerZIndex(String markerId, float zIndex) {
        if (!this.markers.containsKey(markerId)) {
            Log.d(TAG, "No marker to re-order for markerId=" + markerId);
            return;
        }
        this.markerZIndices.put(markerId, zIndex);
        this.reorderMarkersByZIndex();
    }

    /**
     * osmdroid draws overlays in list order with no separate z-index concept, so "raising" a
     * marker means re-inserting every marker into the overlay list sorted by the z-index this
     * class tracks on its behalf. Cheap enough at the scale one account's tags reach.
     */
    private void reorderMarkersByZIndex() {
        if (this.mapView == null) return;

        List<Marker> ordered = this.markers.entrySet().stream()
                .sorted(Map.Entry.comparingByKey((a, b) -> {
                    float za = this.markerZIndices.getOrDefault(a, 0f);
                    float zb = this.markerZIndices.getOrDefault(b, 0f);
                    return Float.compare(za, zb);
                }))
                .map(Map.Entry::getValue)
                .collect(Collectors.toList());

        for (Marker m : ordered) {
            this.mapView.getOverlays().remove(m);
        }
        this.mapView.getOverlays().addAll(ordered);
        this.mapView.invalidate();
    }

    @Override
    public void clearMarkers() {
        for (Marker marker : this.markers.values()) {
            this.mapView.getOverlays().remove(marker);
        }
        this.markers.clear();
        this.markerZIndices.clear();
        this.mapView.invalidate();
    }

    @Override
    public String addPolyline(MapPolyline polyline) {
        if (this.mapView == null) {
            Log.w(TAG, "Map is not ready yet, cannot add polyline");
            return polyline.getId();
        }

        Polyline osmPolyline = new Polyline(this.mapView);
        List<GeoPoint> points = polyline.getPoints().stream()
                .map(p -> new GeoPoint(p.getLatitude(), p.getLongitude()))
                .collect(Collectors.toList());
        osmPolyline.setPoints(points);
        osmPolyline.getOutlinePaint().setColor(polyline.getColor());
        osmPolyline.getOutlinePaint().setStrokeWidth(polyline.getWidth());
        osmPolyline.getOutlinePaint().setAlpha(Math.round(polyline.getAlpha() * 255));
        if (polyline.isDotted()) {
            float[] pattern = polyline.getPattern() != null ? polyline.getPattern() : new float[]{10f, 10f};
            osmPolyline.getOutlinePaint().setPathEffect(new DashPathEffect(pattern, 0));
            // With a dash of nearly nothing, a round cap is what makes a dot of it
            osmPolyline.getOutlinePaint().setStrokeCap(Paint.Cap.ROUND);
        }
        // Not implemented: `geodesic` draws a great-circle path rather than a straight one
        // between points. osmdroid's Polyline does not do this itself, and the segments this
        // app draws (location history between consecutive fixes) are short enough that the two
        // are visually identical - so this is a documented gap rather than a silent one.

        this.polylines.put(polyline.getId(), osmPolyline);
        osmPolyline.setInfoWindow(null);
        this.mapView.getOverlays().add(osmPolyline);
        // Pins stay above the lines that lead to them
        this.reorderMarkersByZIndex();
        this.mapView.invalidate();

        return polyline.getId();
    }

    @Override
    public void removePolyline(String polylineId) {
        Polyline polyline = this.polylines.remove(polylineId);
        if (polyline != null && this.mapView != null) {
            this.mapView.getOverlays().remove(polyline);
            this.mapView.invalidate();
        }
    }

    @Override
    public void clearPolylines() {
        for (Polyline polyline : this.polylines.values()) {
            this.mapView.getOverlays().remove(polyline);
        }
        this.polylines.clear();
        this.mapView.invalidate();
    }

    /**
     * Runs {@code action} once the map view has a size - immediately when it already has one.
     *
     * <p>osmdroid scrolls in pixels, and a camera call on a zero-sized MapView centers half a
     * screen wrong: the restored view then opens consistently off to one side. onMapReady
     * fires straight out of {@link #initialize}, before the first layout, so the camera
     * restore is the call that reliably hits this.
     */
    private void whenLaidOut(final Runnable action) {
        if (this.mapView.getWidth() == 0) {
            this.mapView.addOnFirstLayoutListener(
                    (v, left, top, right, bottom) -> action.run());
        } else {
            action.run();
        }
    }

    @Override
    public void moveCamera(double latitude, double longitude, float zoom) {
        if (this.controller == null) return;
        this.whenLaidOut(() -> {
            this.controller.setCenter(new GeoPoint(latitude, longitude));
            this.controller.setZoom((double) zoom);
        });
    }

    @Override
    public void animateCamera(double latitude, double longitude, float zoom, Runnable callback) {
        if (this.controller == null) return;
        // Position and zoom animated together in one call - a prior version set zoom instantly
        // then animated position alone, which left the zoom looking like it had not moved: the
        // jump to the target zoom happened before the pan animation gave the eye anything to
        // track it against.
        //
        // osmdroid's animateTo has no reliable "animation finished" callback across its public
        // API (unlike Google's AMap.CancelableCallback), so the caller's callback runs once the
        // animation has had time to finish rather than on a true completion event. 300ms is
        // osmdroid's own default MapView animation speed.
        this.whenLaidOut(() -> this.controller.animateTo(
                new GeoPoint(latitude, longitude), (double) zoom, 300L));
        if (callback != null) {
            this.mapView.postDelayed(callback, 300);
        }
    }

    @Override
    public void setOnMapClickListener(OnMapClickListener listener) {
        this.onMapClickListener = listener;
    }

    @Override
    public void setOnMarkerClickListener(OnMarkerClickListener listener) {
        this.onMarkerClickListener = listener;
    }

    @Override
    public void setPadding(int left, int top, int right, int bottom) {
        // No equivalent in this osmdroid version: MapView has no padding concept the way
        // Google's GoogleMap.setPadding shifts where the logo/controls and the effective center
        // sit. Matches AMapProvider's own no-op for the same call.
        Log.d(TAG, "setPadding has no osmdroid equivalent; ignoring: " + left + ", " + top + ", " + right + ", " + bottom);
    }

    @Override
    public CameraPosition getCameraPosition() {
        if (this.mapView == null) return null;
        GeoPoint center = (GeoPoint) this.mapView.getMapCenter();
        return new CameraPosition(center.getLatitude(), center.getLongitude(),
                (float) this.mapView.getZoomLevelDouble());
    }

    @Override
    public void setMyLocationButtonEnabled(boolean enabled) {
        // **Nothing to toggle, and deliberately not the dot.** osmdroid has no built-in button of
        // its own the way Google and AMap do - the app draws its own (`button_my_location`) - so
        // there is nothing here to show or hide.
        //
        // This used to move the location overlay instead, which read as reasonable and meant the
        // dot was governed by a method about a button: MapsActivity turns the button off at
        // startup, so on this provider that turned the dot off and nothing ever turned it back
        // on. The map simply never showed where you were. The dot is setMyLocationEnabled.
    }

    @Override
    public void setMyLocationEnabled(boolean enabled) {
        if (this.mapView == null) return;
        if (enabled) {
            if (this.myLocationOverlay == null) {
                this.myLocationOverlay = new MyLocationNewOverlay(
                        new GpsMyLocationProvider(this.activity), this.mapView);
                // A dot rather than osmdroid's walking figure, and the same dot while moving
                final Bitmap dot = RoundMarkers.myLocation(this.activity.getResources());
                this.myLocationOverlay.setPersonIcon(dot);
                this.myLocationOverlay.setPersonAnchor(.5f, .5f);
                this.myLocationOverlay.setDirectionIcon(dot);
                this.myLocationOverlay.setDirectionAnchor(.5f, .5f);
            }
            this.myLocationOverlay.enableMyLocation();
            if (!this.mapView.getOverlays().contains(this.myLocationOverlay)) {
                this.mapView.getOverlays().add(this.myLocationOverlay);
            }
        } else if (this.myLocationOverlay != null) {
            this.myLocationOverlay.disableMyLocation();
            this.mapView.getOverlays().remove(this.myLocationOverlay);
        }
        this.mapView.invalidate();
    }

    @Override
    public void setRotateGesturesEnabled(boolean enabled) {
        if (this.mapView == null) return;
        if (enabled) {
            if (this.rotationGestureOverlay == null) {
                this.rotationGestureOverlay = new RotationGestureOverlay(this.mapView);
                this.rotationGestureOverlay.setEnabled(true);
            }
            if (!this.mapView.getOverlays().contains(this.rotationGestureOverlay)) {
                this.mapView.getOverlays().add(this.rotationGestureOverlay);
            }
        } else if (this.rotationGestureOverlay != null) {
            this.mapView.getOverlays().remove(this.rotationGestureOverlay);
        }
    }

    @Override
    public void setCompassEnabled(boolean enabled) {
        if (this.mapView == null) return;
        if (enabled) {
            if (this.compassOverlay == null) {
                this.compassOverlay = new CompassOverlay(
                        this.activity, new InternalCompassOrientationProvider(this.activity), this.mapView);
            }
            this.compassOverlay.enableCompass();
            if (!this.mapView.getOverlays().contains(this.compassOverlay)) {
                this.mapView.getOverlays().add(this.compassOverlay);
            }
        } else if (this.compassOverlay != null) {
            this.compassOverlay.disableCompass();
            this.mapView.getOverlays().remove(this.compassOverlay);
        }
    }

    @Override
    public void setMapToolbarEnabled(boolean enabled) {
        // No equivalent in osmdroid: Google's map toolbar (directions/open-in-Maps shortcuts) is
        // a Play Services feature with nothing OSM-side to toggle.
        Log.d(TAG, "setMapToolbarEnabled has no osmdroid equivalent; ignoring: " + enabled);
    }

    @Override
    public void clear() {
        clearMarkers();
        clearPolylines();
    }

    @Override
    public View getMapView() {
        return this.mapView;
    }

    /** Called from the activity's onResume - osmdroid needs this to resume tile loading. */
    /**
     * Two levels closer in than Google's default.
     *
     * <p>osmdroid indexes the same standard tile pyramid, but the tiles it draws carry less
     * label and building detail per level, so the reference level 16 opens on a view that reads
     * as further out than the same number does on Google's. This is a judgement about what the
     * user sees rather than a correction to the number.
     */
    @Override
    public float initialZoom() {
        return 18.0f;
    }

    @Override
    public void onResume() {
        if (this.mapView != null) {
            this.mapView.onResume();
        }
    }

    /** Called from the activity's onPause - osmdroid needs this to release tile resources. */
    @Override
    public void onPause() {
        if (this.mapView != null) {
            this.mapView.onPause();
        }
    }

    /** Called from the activity's onDestroy. */
    @Override
    public void onDestroy() {
        if (this.myLocationOverlay != null) {
            this.myLocationOverlay.disableMyLocation();
        }
        if (this.compassOverlay != null) {
            this.compassOverlay.disableCompass();
        }
        if (this.mapView != null) {
            this.mapView.onDetach();
        }
    }
}
