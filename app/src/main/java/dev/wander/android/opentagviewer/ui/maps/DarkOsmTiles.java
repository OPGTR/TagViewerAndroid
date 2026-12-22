package dev.wander.android.opentagviewer.ui.maps;

import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.util.Log;

import org.osmdroid.tileprovider.ReusableBitmapDrawable;
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase;
import org.osmdroid.tileprovider.tilesource.TileSourceFactory;
import org.osmdroid.tileprovider.tilesource.XYTileSource;

import java.io.InputStream;

/**
 * OpenStreetMap's standard tiles, recoloured dark as they are decoded.
 *
 * <p><b>The same tiles and the same cache.</b> It carries the standard source's name, addresses
 * and usage policy, so what is on disk is OpenStreetMap's untouched tile and switching between
 * light and dark downloads nothing again. osmdroid calls {@code getDrawable} on its tile-loading
 * threads, so the work is off the main thread.
 */
final class DarkOsmTiles extends XYTileSource {
    private static final String TAG = DarkOsmTiles.class.getSimpleName();

    DarkOsmTiles() {
        this((XYTileSource) TileSourceFactory.MAPNIK);
    }

    private DarkOsmTiles(final XYTileSource standard) {
        super(standard.name(), standard.getMinimumZoomLevel(), standard.getMaximumZoomLevel(),
                standard.getTileSizePixels(), ".png",
                new String[] {((OnlineTileSourceBase) standard).getBaseUrl()},
                standard.getCopyrightNotice(), standard.getTileSourcePolicy());
    }

    @Override
    public Drawable getDrawable(final String filePath) throws LowMemoryException {
        return dark(super.getDrawable(filePath));
    }

    @Override
    public Drawable getDrawable(final InputStream fileInputStream) throws LowMemoryException {
        return dark(super.getDrawable(fileInputStream));
    }

    /** The tile recoloured in its own bitmap, or in a copy where that bitmap cannot be written. */
    static Drawable dark(final Drawable tile) {
        if (!(tile instanceof BitmapDrawable)) {
            return tile;
        }
        final Bitmap original = ((BitmapDrawable) tile).getBitmap();
        if (original == null) {
            return tile;
        }
        try {
            final int width = original.getWidth();
            final int height = original.getHeight();
            final int[] pixels = new int[width * height];
            original.getPixels(pixels, 0, width, 0, 0, width, height);
            DarkTileColours.recolour(pixels);
            if (original.isMutable()) {
                // In place, so osmdroid's bitmap pool still gets back the bitmap it lent
                original.setPixels(pixels, 0, width, 0, 0, width, height);
                return tile;
            }
            final Bitmap copy = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            copy.setPixels(pixels, 0, width, 0, 0, width, height);
            return new ReusableBitmapDrawable(copy);
        } catch (final RuntimeException | OutOfMemoryError e) {
            // A light tile beats a hole in the map
            Log.w(TAG, "Could not darken a map tile", e);
            return tile;
        }
    }
}
