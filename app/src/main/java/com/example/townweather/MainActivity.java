package com.example.townweather;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.drawable.GradientDrawable;
import android.location.Address;
import android.location.Geocoder;
import android.net.Uri;
import android.os.Bundle;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.util.Pair;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.AutoCompleteTextView;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.osmdroid.config.Configuration;
import org.osmdroid.views.MapView;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.function.Consumer;

public class MainActivity extends Activity {

    private final Ui ui = new Ui(this);
    private LocationFinder locationFinder;
    private WeatherMap weatherMap;
    private SharedPreferences prefs;

    private boolean fahrenheit;
    private int forecastDays;

    // Replies for a place the user has since moved away from are dropped
    private int requested, shown;

    private double lat, lon;
    private String placeName;
    private JSONObject forecast; // kept so unit and day changes redraw without refetching
    private List<Api.Place> cities;
    private JSONArray citiesOutlook;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // must run before the MapView is inflated
        Configuration.getInstance().load(this, getSharedPreferences("osmdroid", MODE_PRIVATE));
        Configuration.getInstance().setUserAgentValue(Api.USER_AGENT);
        setContentView(R.layout.activity_main);

        prefs = getPreferences(MODE_PRIVATE);
        fahrenheit = prefs.getBoolean("fahrenheit", false);
        forecastDays = prefs.getInt("forecastDays", 7);
        locationFinder = new LocationFinder(this);
        weatherMap = new WeatherMap(this, findViewById(R.id.map), findViewById(R.id.mapTypeButton),
                point -> showWeather(point.getLatitude(), point.getLongitude(), null));
        findViewById(R.id.mapFrame).setClipToOutline(true); // rounded corners
        setSky(Condition.CLEAR.sky(false));

        setUpSearch();
        setUpUnitButton();
        setUpDayPicker();
        findViewById(R.id.locationButton).setOnClickListener(v -> useMyLocation());
        findViewById(R.id.openMapsButton).setOnClickListener(v -> openInMaps());
        findViewById(R.id.nearbyStatus).setOnClickListener(v -> loadNearbyCities()); // retry

        useMyLocation();
    }

    @Override protected void onResume() {
        super.onResume();
        this.<MapView>findViewById(R.id.map).onResume();
    }

    @Override protected void onPause() {
        super.onPause();
        this.<MapView>findViewById(R.id.map).onPause();
    }

    @Override protected void onDestroy() {
        locationFinder.cancel();
        super.onDestroy();
    }

    // ---------------- Controls ----------------

    private void setUpSearch() {
        AutoCompleteTextView input = findViewById(R.id.townInput);
        input.setAdapter(new TownAdapter(this));
        input.setOnItemClickListener((parent, view, position, id) -> {
            Api.Place town = (Api.Place) parent.getItemAtPosition(position);
            hideKeyboard(input);
            showWeather(town.lat, town.lon, town.name);
        });
        input.setOnEditorActionListener((view, actionId, event) -> {
            if (actionId != EditorInfo.IME_ACTION_SEARCH) return false;
            search(input);
            return true;
        });
        findViewById(R.id.searchButton).setOnClickListener(v -> search(input));
    }

    private void setUpUnitButton() {
        Button button = findViewById(R.id.unitButton);
        showUnit(button);
        button.setOnClickListener(v -> {
            fahrenheit = !fahrenheit;
            prefs.edit().putBoolean("fahrenheit", fahrenheit).apply();
            showUnit(button);
            render();
        });
    }

    /** "°C  °F" with the unit not in use faded. */
    private void showUnit(Button button) {
        SpannableString text = new SpannableString("°C  °F");
        int faded = fahrenheit ? 0 : 4;
        text.setSpan(new ForegroundColorSpan(0x66FFFFFF), faded, faded + 2, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        button.setText(text);
    }

    private void setUpDayPicker() {
        String[] options = new String[7];
        for (int i = 0; i < options.length; i++) options[i] = i == 0 ? "1 day" : (i + 1) + " days";
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, R.layout.item_days, options);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);

        Spinner picker = findViewById(R.id.daysSpinner);
        picker.setAdapter(adapter);
        picker.setSelection(forecastDays - 1);
        picker.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (forecastDays == position + 1) return;
                forecastDays = position + 1;
                prefs.edit().putInt("forecastDays", forecastDays).apply();
                render();
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });
    }

    private void openInMaps() {
        if (placeName == null) {
            toast("Search a place first");
            return;
        }
        Uri uri = Uri.parse("geo:" + lat + "," + lon + "?q=" + lat + "," + lon + "(" + Uri.encode(placeName) + ")");
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, uri));
        } catch (Exception e) {
            toast("No maps app installed");
        }
    }

    // ---------------- Choosing a place ----------------

    private void search(AutoCompleteTextView input) {
        String query = input.getText().toString().trim();
        if (query.isEmpty()) {
            toast("Type a town name");
            return;
        }
        input.dismissDropDown();
        hideKeyboard(input);
        locationFinder.cancel();
        status("Searching “" + query + "”…");
        int request = ++requested;
        background(() -> Api.findTowns(query, 1), towns -> {
            if (request != requested) return;
            if (towns.isEmpty()) status("No town called “" + query + "” found");
            else showWeather(towns.get(0).lat, towns.get(0).lon, towns.get(0).name);
        }, error -> status("Search failed. Check your connection."));
    }

    private void useMyLocation() {
        if (!LocationFinder.isPermitted(this)) {
            requestPermissions(LocationFinder.PERMISSIONS, 1);
            return;
        }
        ++requested; // a slower earlier search must not override this
        status("Finding your location…");
        locationFinder.find(
                location -> showWeather(location.getLatitude(), location.getLongitude(), null),
                this::status);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        if (LocationFinder.isPermitted(this)) useMyLocation();
        else status("Location permission denied. Search a town instead.");
    }

    /** A null name is looked up from the coordinates. */
    private void showWeather(double newLat, double newLon, String name) {
        locationFinder.cancel();
        status("Loading…");
        int request = ++requested;
        background(() -> Pair.create(name != null ? name : townName(newLat, newLon), Api.forecast(newLat, newLon)),
                result -> {
                    if (request != requested) return;
                    shown = request;
                    lat = newLat;
                    lon = newLon;
                    placeName = result.first;
                    forecast = result.second;
                    cities = null;
                    render();
                    weatherMap.show(lat, lon);
                    loadNearbyCities();
                    loadAirQuality();
                    loadAlerts();
                },
                error -> {
                    if (request == requested) status("Couldn't load the weather. Check your connection.");
                });
    }

    private String townName(double atLat, double atLon) {
        try {
            List<Address> matches = new Geocoder(this, Locale.getDefault()).getFromLocation(atLat, atLon, 1);
            if (matches != null && !matches.isEmpty()) {
                Address a = matches.get(0);
                String town = a.getLocality() != null ? a.getLocality()
                        : a.getSubAdminArea() != null ? a.getSubAdminArea() : a.getAdminArea();
                if (town == null) return a.getCountryName() != null ? a.getCountryName() : "Unknown place";
                return a.getCountryName() != null ? town + ", " + a.getCountryName() : town;
            }
        } catch (Exception ignored) {
            // offline or no geocoder on this device
        }
        return "Selected location";
    }

    // ---------------- Extra data for the shown place ----------------

    private void loadNearbyCities() {
        int request = shown;
        this.<LinearLayout>findViewById(R.id.nearbyList).removeAllViews();
        nearbyStatus("Finding nearby cities…", false);
        findViewById(R.id.nearbyPanel).setVisibility(View.VISIBLE);

        double atLat = lat, atLon = lon;
        background(() -> {
            List<Api.Place> found = Api.nearbyCities(atLat, atLon);
            return Pair.create(found, Api.outlook(found));
        }, result -> {
            if (request != shown) return;
            cities = result.first;
            citiesOutlook = result.second;
            renderNearbyCities();
        }, error -> {
            if (request == shown) nearbyStatus("Couldn't load nearby cities. Tap to retry.", true);
        });
    }

    private void loadAirQuality() {
        int request = shown;
        double atLat = lat, atLon = lon;
        setText(R.id.air, "–");
        background(() -> Api.airQuality(atLat, atLon), quality -> {
            if (request == shown) setText(R.id.air, quality);
        }, error -> {
            if (request == shown) setText(R.id.air, "Unavailable");
        });
    }

    private void loadAlerts() {
        int request = shown;
        double atLat = lat, atLon = lon;
        showAlerts("Checking cyclone and flood alerts…", false);
        background(() -> Api.disasterAlerts(atLat, atLon), alerts -> {
            if (request != shown) return;
            if (alerts.isEmpty()) showAlerts("No cyclone or flood alerts nearby (GDACS)", false);
            else showAlerts(alerts, true);
        }, error -> {
            // a failed check must never read as "all clear"
            if (request == shown) showAlerts("Could not check cyclone and flood alerts", false);
        });
    }

    // ---------------- Rendering ----------------

    private void render() {
        if (forecast == null) return;
        try {
            renderCurrent();
            renderWarnings();
            renderHourly();
            renderDaily();
            renderNearbyCities();
        } catch (JSONException | ParseException e) {
            status("Could not read weather data");
        }
    }

    private void renderCurrent() throws JSONException {
        JSONObject current = forecast.getJSONObject("current");
        JSONObject daily = forecast.getJSONObject("daily");
        Condition condition = Condition.of(current.getInt("weather_code"));
        boolean night = current.getInt("is_day") == 0;
        String temperature = degrees(current.getDouble("temperature_2m"));

        findViewById(R.id.status).setVisibility(View.GONE);
        setText(R.id.place, placeName);
        setText(R.id.temp, temperature);
        setText(R.id.condition, condition.label);
        setText(R.id.details, "High " + degrees(daily.getJSONArray("temperature_2m_max").getDouble(0))
                + "  ·  Low " + degrees(daily.getJSONArray("temperature_2m_min").getDouble(0))
                + "  ·  Feels like " + degrees(current.getDouble("apparent_temperature")));
        this.<ImageView>findViewById(R.id.icon).setImageResource(condition.icon(night));

        setText(R.id.humidity, current.getInt("relative_humidity_2m") + "%");
        setText(R.id.wind, Math.round(current.getDouble("wind_speed_10m")) + " km/h");
        setText(R.id.rain, daily.getJSONArray("precipitation_probability_max").optInt(0) + "%");
        setText(R.id.uv, String.valueOf(Math.round(daily.getJSONArray("uv_index_max").optDouble(0, 0))));
        setText(R.id.sunrise, clock(daily.getJSONArray("sunrise").getString(0)));
        setText(R.id.sunset, clock(daily.getJSONArray("sunset").getString(0)));

        setSky(condition.sky(night));
        weatherMap.setMarkerTitle(placeName + "\n" + temperature + ", " + condition.label);
    }

    private void renderWarnings() throws JSONException {
        String[] dayNames = {"Today", "Tomorrow", "In 2 days"};
        LinearLayout list = findViewById(R.id.warnings);
        list.removeAllViews();
        for (int day = 0; day < dayNames.length; day++) {
            List<String> hazards = Condition.hazards(forecast.getJSONObject("daily"), day);
            if (hazards.isEmpty()) continue;
            LinearLayout row = ui.row();
            row.addView(ui.icon(R.drawable.ic_warning, "Warning", 24));
            TextView what = ui.text(String.join(", ", hazards), 15, Ui.WHITE);
            what.setPadding(ui.dp(12), 0, ui.dp(12), 0);
            row.addView(what, Ui.fill());
            row.addView(ui.text(dayNames[day], 13, Ui.DIM));
            list.addView(row);
        }
        if (list.getChildCount() == 0) {
            list.addView(ui.text("No severe weather in the 3-day forecast", 14, Ui.WHITE));
        }
        findViewById(R.id.warningPanel).setVisibility(View.VISIBLE);
    }

    private void renderHourly() throws JSONException {
        JSONObject hourly = forecast.getJSONObject("hourly");
        JSONArray times = hourly.getJSONArray("time");
        LinearLayout strip = findViewById(R.id.hourly);
        strip.removeAllViews();
        for (int i = 0; i < times.length(); i++) {
            Condition condition = Condition.of(hourly.getJSONArray("weather_code").getInt(i));
            boolean night = hourly.getJSONArray("is_day").getInt(i) == 0;
            int rainChance = hourly.getJSONArray("precipitation_probability").optInt(i);

            LinearLayout column = ui.column();
            column.setGravity(Gravity.CENTER_HORIZONTAL);
            column.addView(ui.text(i == 0 ? "Now" : clock(times.getString(i)), 12, Ui.DIM), Ui.wrap());
            ImageView image = ui.icon(condition.icon(night), condition.label, 28);
            ((LinearLayout.LayoutParams) image.getLayoutParams()).setMargins(0, ui.dp(8), 0, ui.dp(8));
            column.addView(image);
            column.addView(ui.text(degrees(hourly.getJSONArray("temperature_2m").getDouble(i)), 16, Ui.WHITE),
                    Ui.wrap());
            // only worth mentioning from 10%
            column.addView(ui.text(rainChance >= 10 ? rainChance + "%" : " ", 12, Ui.BLUE), Ui.wrap());
            strip.addView(column, new LinearLayout.LayoutParams(ui.dp(56), LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        findViewById(R.id.hourlyPanel).setVisibility(View.VISIBLE);
    }

    private void renderDaily() throws JSONException, ParseException {
        JSONObject daily = forecast.getJSONObject("daily");
        JSONArray dates = daily.getJSONArray("time");
        SimpleDateFormat iso = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        SimpleDateFormat dayName = new SimpleDateFormat("EEE d", Locale.getDefault());
        LinearLayout list = findViewById(R.id.forecast);
        list.removeAllViews();
        // index 0 is today, already shown at the top
        for (int i = 1; i <= forecastDays && i < dates.length(); i++) {
            Condition condition = Condition.of(daily.getJSONArray("weather_code").getInt(i));
            LinearLayout row = ui.row();
            row.addView(ui.text(dayName.format(iso.parse(dates.getString(i))), 15, Ui.WHITE), Ui.fill());
            row.addView(ui.icon(condition.icon(false), condition.label, 24));
            addTemperature(row, daily.getJSONArray("temperature_2m_min").getDouble(i), 56, Ui.DIM);
            addTemperature(row, daily.getJSONArray("temperature_2m_max").getDouble(i), 48, Ui.WHITE);
            list.addView(row);
        }
        findViewById(R.id.forecastPanel).setVisibility(View.VISIBLE);
    }

    private void addTemperature(LinearLayout row, double celsius, int widthDp, int color) {
        TextView view = ui.text(degrees(celsius), 15, color);
        view.setGravity(Gravity.END);
        row.addView(view, new LinearLayout.LayoutParams(ui.dp(widthDp), LinearLayout.LayoutParams.WRAP_CONTENT));
    }

    private void renderNearbyCities() {
        if (cities == null) return;
        if (cities.isEmpty()) {
            nearbyStatus("No cities found nearby", false);
            return;
        }
        LinearLayout list = findViewById(R.id.nearbyList);
        list.removeAllViews();
        try {
            for (int i = 0; i < cities.size(); i++) {
                Api.Place city = cities.get(i);
                JSONObject current = citiesOutlook.getJSONObject(i).getJSONObject("current");
                JSONObject daily = citiesOutlook.getJSONObject(i).getJSONObject("daily");
                Condition condition = Condition.of(current.getInt("weather_code"));
                Set<String> hazards = new LinkedHashSet<>(Condition.hazards(daily, 0));
                hazards.addAll(Condition.hazards(daily, 1));

                LinearLayout middle = ui.column();
                middle.setPadding(ui.dp(12), 0, ui.dp(12), 0);
                middle.addView(ui.text(city.name, 16, Ui.WHITE));
                middle.addView(ui.text(condition.label + " · " + Math.round(city.km) + " km", 13, Ui.DIM));
                if (!hazards.isEmpty()) middle.addView(ui.text(String.join(", ", hazards), 13, Ui.AMBER));

                LinearLayout row = ui.row();
                row.addView(ui.icon(condition.icon(current.getInt("is_day") == 0), condition.label, 32));
                row.addView(middle, Ui.fill());
                row.addView(ui.text(degrees(current.getDouble("temperature_2m")), 22, Ui.WHITE));
                ui.makeTappable(row, () -> {
                    this.<ScrollView>findViewById(R.id.root).smoothScrollTo(0, 0);
                    showWeather(city.lat, city.lon, city.name);
                });
                list.addView(row);
            }
            findViewById(R.id.nearbyStatus).setVisibility(View.GONE);
        } catch (JSONException e) {
            nearbyStatus("Couldn't load nearby cities. Tap to retry.", true);
        }
    }

    // ---------------- Helpers ----------------

    private String degrees(double celsius) {
        return Math.round(fahrenheit ? celsius * 9 / 5 + 32 : celsius) + "°";
    }

    /** "2026-12-28T06:40" becomes "06:40". */
    private static String clock(String isoTime) {
        return isoTime.substring(11);
    }

    private void setText(int id, String text) {
        this.<TextView>findViewById(id).setText(text);
    }

    private void status(String message) {
        setText(R.id.status, message);
        findViewById(R.id.status).setVisibility(View.VISIBLE);
    }

    private void nearbyStatus(String message, boolean canRetry) {
        TextView view = findViewById(R.id.nearbyStatus);
        view.setText(message);
        view.setClickable(canRetry);
        view.setVisibility(View.VISIBLE);
    }

    private void showAlerts(String message, boolean active) {
        TextView view = findViewById(R.id.alerts);
        view.setText(message);
        view.setCompoundDrawablesRelativeWithIntrinsicBounds(active ? R.drawable.ic_alert : 0, 0, 0, 0);
    }

    private void setSky(int[] colors) {
        findViewById(R.id.root).setBackground(
                new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, colors));
        getWindow().setStatusBarColor(colors[0]);
    }

    private void hideKeyboard(View view) {
        ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                .hideSoftInputFromWindow(view.getWindowToken(), 0);
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    /** Runs work off the main thread and delivers the result or error back on it. */
    private <T> void background(Callable<T> work, Consumer<T> done, Consumer<Exception> failed) {
        new Thread(() -> {
            try {
                T result = work.call();
                runOnUiThread(() -> done.accept(result));
            } catch (Exception e) {
                runOnUiThread(() -> failed.accept(e));
            }
        }).start();
    }
}
