package com.example.townweather;

import android.content.Context;
import android.widget.ArrayAdapter;
import android.widget.Filter;

import java.util.List;

/** Search suggestions. Filtering already runs off the main thread and drops stale queries. */
final class TownAdapter extends ArrayAdapter<Api.Place> {

    private final Filter filter = new Filter() {
        @Override protected FilterResults performFiltering(CharSequence query) {
            FilterResults results = new FilterResults();
            if (query == null || query.toString().trim().length() < 2) return results;
            try {
                results.values = Api.findTowns(query.toString().trim(), 6);
            } catch (Exception ignored) {
                // offline: no suggestions
            }
            return results;
        }

        @SuppressWarnings("unchecked")
        @Override protected void publishResults(CharSequence query, FilterResults results) {
            clear();
            if (results.values != null) addAll((List<Api.Place>) results.values);
        }
    };

    TownAdapter(Context context) {
        super(context, android.R.layout.simple_dropdown_item_1line);
    }

    @Override public Filter getFilter() {
        return filter;
    }
}
