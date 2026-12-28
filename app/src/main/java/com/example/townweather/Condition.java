package com.example.townweather;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** WMO weather codes grouped by upper bound: https://open-meteo.com/en/docs */
enum Condition {
    CLEAR(0, "Clear sky", R.drawable.ic_clear, 0xFF1555A8, 0xFF3279BC),
    CLOUDY(3, "Partly cloudy", R.drawable.ic_partly, 0xFF35597A, 0xFF52789A),
    FOG(48, "Fog", R.drawable.ic_fog, 0xFF515A70, 0xFF717A8C),
    DRIZZLE(57, "Drizzle", R.drawable.ic_drizzle, 0xFF37536E, 0xFF546D83),
    RAIN(67, "Rain", R.drawable.ic_rain, 0xFF273A45, 0xFF45606F),
    SNOW(77, "Snow", R.drawable.ic_snow, 0xFF47608A, 0xFF66809F),
    RAIN_SHOWERS(82, "Rain showers", R.drawable.ic_rain, 0xFF273A45, 0xFF45606F),
    SNOW_SHOWERS(86, "Snow showers", R.drawable.ic_snow, 0xFF47608A, 0xFF66809F),
    THUNDERSTORM(99, "Thunderstorm", R.drawable.ic_thunder, 0xFF1C1D1F, 0xFF3A3D40);

    private final int maxCode;
    private final int icon;
    private final int skyTop, skyBottom;
    final String label;

    Condition(int maxCode, String label, int icon, int skyTop, int skyBottom) {
        this.maxCode = maxCode;
        this.label = label;
        this.icon = icon;
        this.skyTop = skyTop;
        this.skyBottom = skyBottom;
    }

    static Condition of(int code) {
        for (Condition c : values()) if (code <= c.maxCode) return c;
        return THUNDERSTORM;
    }

    int icon(boolean night) {
        if (night && this == CLEAR) return R.drawable.ic_moon;
        if (night && this == CLOUDY) return R.drawable.ic_partly_night;
        return icon;
    }

    int[] sky(boolean night) {
        return night ? new int[]{0xFF0B161D, 0xFF213F4E} : new int[]{skyTop, skyBottom};
    }

    /**
     * Hazards in one forecast day by our own thresholds, not an official warning.
     * A missing value reads as NaN, which never crosses a threshold.
     */
    static List<String> hazards(JSONObject daily, int day) throws JSONException {
        List<String> found = new ArrayList<>();
        Condition condition = of(daily.getJSONArray("weather_code").optInt(day));
        double rain = daily.getJSONArray("precipitation_sum").optDouble(day);
        double gust = daily.getJSONArray("wind_gusts_10m_max").optDouble(day);
        if (condition == THUNDERSTORM) found.add("Thunderstorms");
        // India Meteorological Department limits for "heavy" and "very heavy" rain
        if (rain >= 115.6) found.add("Very heavy rain");
        else if (rain >= 64.5) found.add("Heavy rain");
        if (gust >= 90) found.add("Damaging winds");
        else if (gust >= 60) found.add("Strong winds");
        if (daily.getJSONArray("apparent_temperature_max").optDouble(day) >= 40) found.add("Extreme heat");
        if (daily.getJSONArray("temperature_2m_min").optDouble(day) <= 4) found.add("Cold");
        if (condition == SNOW || condition == SNOW_SHOWERS) found.add("Snow");
        if (condition == FOG) found.add("Fog");
        return found;
    }
}
