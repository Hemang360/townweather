package com.example.townweather;

import android.annotation.SuppressLint;
import android.content.Context;
import android.widget.Button;

import org.osmdroid.events.MapEventsReceiver;
import org.osmdroid.tileprovider.tilesource.ITileSource;
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase;
import org.osmdroid.tileprovider.tilesource.TileSourceFactory;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.util.MapTileIndex;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.CopyrightOverlay;
import org.osmdroid.views.overlay.MapEventsOverlay;
import org.osmdroid.views.overlay.Marker;

import java.util.function.Consumer;

final class WeatherMap {

    // tile.openstreetmap.org blocks apps and CARTO needs a key. Esri is fine for development;
    // a published app should use a keyed provider such as ArcGIS or MapTiler.
    private static final ITileSource[] SOURCES = {
            esri("EsriStreet", "World_Street_Map", "Tiles © Esri, HERE, Garmin, © OpenStreetMap contributors"),
            TileSourceFactory.OpenTopo,
            esri("EsriSatellite", "World_Imagery", "Tiles © Esri, Maxar, Earthstar Geographics")};
    private static final String[] NAMES = {"Street", "Terrain", "Satellite"};

    private final MapView map;
    private final Marker marker;
    private int source;

    @SuppressLint("ClickableViewAccessibility") // the listener never consumes the touch
    WeatherMap(Context context, MapView map, Button typeButton, Consumer<GeoPoint> onTap) {
        this.map = map;
        map.setTileSource(SOURCES[0]);
        map.setMultiTouchControls(true);
        // dragging the map must not scroll the page
        map.setOnTouchListener((view, event) -> {
            view.getParent().requestDisallowInterceptTouchEvent(true);
            return false;
        });
        map.getOverlays().add(new CopyrightOverlay(context)); // required by the tile licence
        map.getOverlays().add(new MapEventsOverlay(new MapEventsReceiver() {
            @Override public boolean singleTapConfirmedHelper(GeoPoint point) {
                onTap.accept(point);
                return true;
            }
            @Override public boolean longPressHelper(GeoPoint point) { return false; }
        }));
        map.getController().setZoom(4.0);
        map.getController().setCenter(new GeoPoint(20.0, 78.0));

        marker = new Marker(map);
        marker.setIcon(context.getDrawable(R.drawable.ic_pin));
        marker.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM);

        typeButton.setText(NAMES[0]);
        typeButton.setOnClickListener(v -> {
            source = (source + 1) % SOURCES.length;
            map.setTileSource(SOURCES[source]);
            typeButton.setText(NAMES[source]);
        });
    }

    void show(double lat, double lon) {
        GeoPoint point = new GeoPoint(lat, lon);
        marker.setPosition(point);
        if (!map.getOverlays().contains(marker)) map.getOverlays().add(marker);
        map.getController().animateTo(point, 11.0, 800L);
        map.invalidate();
    }

    void setMarkerTitle(String title) {
        marker.setTitle(title);
    }

    // Esri tile URLs are {z}/{y}/{x}, with y before x
    private static ITileSource esri(String name, String service, String credit) {
        String url = "https://server.arcgisonline.com/ArcGIS/rest/services/" + service + "/MapServer/tile/";
        return new OnlineTileSourceBase(name, 0, 19, 256, "", new String[]{url}, credit) {
            @Override public String getTileURLString(long tile) {
                return getBaseUrl() + MapTileIndex.getZoom(tile) + "/" + MapTileIndex.getY(tile)
                        + "/" + MapTileIndex.getX(tile);
            }
        };
    }
}
