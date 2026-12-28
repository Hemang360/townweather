package com.example.townweather;

import android.location.Location;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Scanner;

/** All network calls. None need an API key. Background threads only. */
final class Api {

    static final String USER_AGENT = "TownWeather/1.0 (Android student project)";

    static final class Place {
        final String name;
        final double lat, lon;
        final float km; // distance from the shown place, 0 for search results

        Place(String name, double lat, double lon, float km) {
            this.name = name;
            this.lat = lat;
            this.lon = lon;
            this.km = km;
        }

        @Override public String toString() { return name; } // shown in the search dropdown
    }

    private Api() { }

    static List<Place> findTowns(String query, int count) throws IOException, JSONException {
        JSONArray results = getJson("https://geocoding-api.open-meteo.com/v1/search?count=" + count
                + "&name=" + URLEncoder.encode(query, "UTF-8")).optJSONArray("results");
        List<Place> towns = new ArrayList<>();
        for (int i = 0; results != null && i < results.length(); i++) {
            JSONObject town = results.getJSONObject(i);
            String name = town.getString("name");
            for (String key : new String[]{"admin1", "country"}) {
                if (!town.optString(key).isEmpty()) name += ", " + town.optString(key);
            }
            towns.add(new Place(name, town.getDouble("latitude"), town.getDouble("longitude"), 0));
        }
        return towns;
    }

    /** Always metric; °F is converted on screen. 8 days = today plus the next 7. */
    static JSONObject forecast(double lat, double lon) throws IOException, JSONException {
        return getJson("https://api.open-meteo.com/v1/forecast?latitude=" + lat + "&longitude=" + lon
                + "&current=temperature_2m,apparent_temperature,relative_humidity_2m,wind_speed_10m,weather_code,is_day"
                + "&hourly=temperature_2m,weather_code,precipitation_probability,is_day&forecast_hours=24"
                + "&daily=weather_code,temperature_2m_max,temperature_2m_min,apparent_temperature_max,precipitation_sum,"
                + "precipitation_probability_max,wind_gusts_10m_max,uv_index_max,sunrise,sunset"
                + "&timezone=auto&forecast_days=8");
    }

    /** The 5 closest OpenStreetMap cities, nearest first. */
    static List<Place> nearbyCities(double lat, double lon) throws IOException, JSONException {
        List<Place> cities = new ArrayList<>();
        // the wider radius is for remote places
        for (int radiusKm : new int[]{300, 1500}) {
            String query = "[out:json][timeout:20];node[place=city](around:"
                    + radiusKm * 1000 + "," + lat + "," + lon + ");out;";
            JSONArray nodes = getJson("https://overpass-api.de/api/interpreter?data="
                    + URLEncoder.encode(query, "UTF-8")).getJSONArray("elements");
            cities.clear();
            for (int i = 0; i < nodes.length(); i++) {
                JSONObject node = nodes.getJSONObject(i);
                JSONObject tags = node.getJSONObject("tags");
                String name = tags.optString("name:en", tags.optString("name"));
                float km = distanceKm(lat, lon, node.getDouble("lat"), node.getDouble("lon"));
                // closer than 10 km is the city already on screen
                if (name.isEmpty() || km < 10) continue;
                cities.add(new Place(name, node.getDouble("lat"), node.getDouble("lon"), km));
            }
            if (cities.size() >= 5) break;
        }
        Collections.sort(cities, Comparator.comparingDouble(city -> city.km));
        return cities.subList(0, Math.min(5, cities.size()));
    }

    /** Current weather and a 2-day outlook per place, in one request. */
    static JSONArray outlook(List<Place> places) throws IOException, JSONException {
        if (places.isEmpty()) return new JSONArray();
        StringBuilder lats = new StringBuilder(), lons = new StringBuilder();
        for (Place p : places) {
            lats.append(lats.length() == 0 ? "" : ",").append(p.lat);
            lons.append(lons.length() == 0 ? "" : ",").append(p.lon);
        }
        String json = getText("https://api.open-meteo.com/v1/forecast?latitude=" + lats + "&longitude=" + lons
                + "&current=temperature_2m,weather_code,is_day&forecast_days=2&timezone=auto"
                + "&daily=weather_code,temperature_2m_min,apparent_temperature_max,precipitation_sum,wind_gusts_10m_max");
        // the reply is an array for several places but a plain object for one
        return new JSONArray(json.startsWith("[") ? json : "[" + json + "]");
    }

    static String airQuality(double lat, double lon) throws IOException, JSONException {
        int aqi = getJson("https://air-quality-api.open-meteo.com/v1/air-quality?latitude=" + lat
                + "&longitude=" + lon + "&current=us_aqi").getJSONObject("current").getInt("us_aqi");
        String level = aqi <= 50 ? "Good" : aqi <= 100 ? "Moderate" : aqi <= 150 ? "Unhealthy for some"
                : aqi <= 200 ? "Unhealthy" : aqi <= 300 ? "Very unhealthy" : "Hazardous";
        return aqi + " · " + level;
    }

    /** Current GDACS (UN / EU) cyclones and floods near the place, one per line. */
    static String disasterAlerts(double lat, double lon) throws IOException, JSONException {
        JSONArray events = getJson("https://www.gdacs.org/gdacsapi/api/events/geteventlist/SEARCH"
                + "?eventlist=TC;FL&alertlevel=Green;Orange;Red").getJSONArray("features");
        List<String> alerts = new ArrayList<>();
        for (int i = 0; i < events.length(); i++) {
            JSONObject event = events.getJSONObject(i);
            JSONObject info = event.getJSONObject("properties");
            if (!"true".equals(info.optString("iscurrent"))) continue;
            JSONArray lonLat = event.getJSONObject("geometry").getJSONArray("coordinates");
            float km = distanceKm(lat, lon, lonLat.getDouble(1), lonLat.getDouble(0));
            // cyclones reach much further than floods
            if (km > ("TC".equals(info.optString("eventtype")) ? 1000 : 300)) continue;
            alerts.add(info.optString("name") + " · " + info.optString("alertlevel")
                    + " alert · " + Math.round(km) + " km away");
        }
        return String.join("\n", alerts);
    }

    private static float distanceKm(double lat1, double lon1, double lat2, double lon2) {
        float[] metres = new float[1];
        Location.distanceBetween(lat1, lon1, lat2, lon2, metres);
        return metres[0] / 1000;
    }

    private static JSONObject getJson(String url) throws IOException, JSONException {
        return new JSONObject(getText(url));
    }

    private static String getText(String url) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(10_000);
        connection.setReadTimeout(25_000); // the city query can be slow
        connection.setRequestProperty("User-Agent", USER_AGENT); // required by Overpass
        try (Scanner scanner = new Scanner(connection.getInputStream(), "UTF-8").useDelimiter("\\A")) {
            return scanner.next();
        } finally {
            connection.disconnect();
        }
    }
}
