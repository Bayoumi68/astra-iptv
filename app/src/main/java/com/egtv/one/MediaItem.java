package com.egtv.one;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Locale;

final class MediaItem {
    enum Kind { LIVE, MOVIE, SERIES, EPISODE }

    final Kind kind;
    final String id;
    final String title;
    final String image;
    final String extension;
    final String seriesId;
    final String season;
    final String number;
    final long added;
    final Facts facts;
    private final String key;
    private volatile String normalizedTitle;

    MediaItem(Kind kind, String id, String title, String image, String extension, String seriesId,
              String season, String number, long added) {
        this(kind, id, title, image, extension, seriesId, season, number, added, Facts.EMPTY);
    }

    MediaItem(Kind kind, String id, String title, String image, String extension, String seriesId,
              String season, String number, long added, Facts facts) {
        this.kind = kind;
        this.id = value(id);
        this.title = value(title);
        this.image = value(image);
        this.extension = value(extension);
        this.seriesId = value(seriesId);
        this.season = value(season);
        this.number = value(number);
        this.added = added;
        this.facts = facts;
        key = key(kind, this.id);
    }

    String key() {
        return key;
    }

    static String key(Kind kind, String id) {
        return kind.name().toLowerCase(Locale.ROOT) + ":" + id;
    }

    String favoriteKey() {
        return kind == Kind.EPISODE && !seriesId.isEmpty() ? key(Kind.SERIES, seriesId) : key;
    }

    String episodeLabel() {
        return season.isEmpty() || number.isEmpty() ? "Episode" : "S" + season + " · E" + number;
    }

    MediaItem withImage(String url) {
        return new MediaItem(kind, id, title, url, extension, seriesId, season, number, added, facts);
    }

    String normalizedTitle() {
        String text = normalizedTitle;
        if (text == null) {
            text = XtreamCatalog.normalize(title);
            normalizedTitle = text;
        }
        return text;
    }

    JSONObject toJson() {
        try {
            return new JSONObject().put("kind", kind.name()).put("id", id).put("title", title)
                    .put("image", image).put("extension", extension).put("seriesId", seriesId)
                    .put("season", season).put("number", number).put("added", added)
                    .put("year", facts.year).put("rating", facts.rating)
                    .put("plot", facts.plot).put("cast", facts.cast);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    static MediaItem fromJson(JSONObject item) {
        if (item == null || item.optString("id").isEmpty()) return null;
        try {
            Kind kind = Kind.valueOf(item.optString("kind"));
            return new MediaItem(kind, item.optString("id"), item.optString("title"),
                    item.optString("image"), item.optString("extension"), item.optString("seriesId"),
                    item.optString("season"), item.optString("number"), item.optLong("added"),
                    new Facts(item.optString("year"), item.optString("rating"),
                            item.optString("plot"), item.optString("cast")));
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    static MediaItem fromJsonString(String json) {
        if (json == null) return null;
        try {
            return fromJson(new JSONObject(json));
        } catch (JSONException ignored) {
            return null;
        }
    }

    private static String value(String value) {
        return value == null ? "" : value;
    }

    static final class Facts {
        static final Facts EMPTY = new Facts("", "", "", "");
        final String year, rating, plot, cast;

        Facts(String year, String rating, String plot, String cast) {
            this.year = limit(year, 4);
            this.rating = limit(rating, 16);
            this.plot = limit(plot, 1800);
            this.cast = limit(cast, 450);
        }

        Facts withFallback(Facts fallback) {
            return new Facts(year.isEmpty() ? fallback.year : year,
                    rating.isEmpty() ? fallback.rating : rating, plot.isEmpty() ? fallback.plot : plot,
                    cast.isEmpty() ? fallback.cast : cast);
        }

        String label() {
            if (year.isEmpty()) return rating.isEmpty() ? "" : "Rating " + rating;
            return year + (rating.isEmpty() ? "" : "  ·  Rating " + rating);
        }

        private static String limit(String text, int max) {
            String clean = value(text).trim();
            return clean.length() <= max ? clean : clean.substring(0, max);
        }
    }
}
