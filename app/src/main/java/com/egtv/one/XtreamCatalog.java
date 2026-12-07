package com.egtv.one;

import android.net.Uri;
import android.os.SystemClock;
import android.util.Base64;
import android.util.JsonReader;
import android.util.JsonToken;

import org.conscrypt.Conscrypt;

import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.net.MalformedURLException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;

final class XtreamCatalog {
    private static final int MAX_ITEMS = 10_000;
    private static final int CATALOG_BYTES = 64 * 1024 * 1024;
    private static final int ARTWORK_BYTES = 4 * 1024 * 1024;
    private static final String[] ARTWORK_FALLBACKS = {
            "movie_image", "stream_icon", "cover", "cover_big", "logo", "icon",
            "info.cover_big", "info.cover", "info.stream_icon"
    };
    private static final int ARTWORK_REDIRECTS = 3;
    private static final int ARTWORK_TIMEOUT_MS = 15_000;
    private static final String[] NO_TITLE_FILTER = new String[0];
    private static final Pattern DIACRITICS = Pattern.compile("[\\p{M}ـ]");
    private static final Pattern TOKEN_BOUNDARIES = Pattern.compile("[^\\p{L}\\p{N}]+");
    private static final Pattern RELEASE_YEAR = Pattern.compile("^\\d{4}");
    private final SourceAccount source;

    XtreamCatalog(SourceAccount source) {
        this.source = source;
    }

    boolean isAuthorized() throws Exception {
        return read(null, null, null, reader -> {
            if (reader.peek() != JsonToken.BEGIN_OBJECT) return false;
            reader.beginObject();
            while (reader.hasNext()) {
                if ("user_info".equals(reader.nextName())) {
                    String auth = field(row(reader), "auth");
                    return "1".equals(auth) || "true".equalsIgnoreCase(auth);
                }
                reader.skipValue();
            }
            return false;
        });
    }

    List<Group> groups(MediaItem.Kind kind) throws Exception {
        return read(action(kind, true), null, null, reader -> {
            List<Group> groups = new ArrayList<>();
            if (!beginArray(reader)) return groups;
            while (reader.hasNext() && groups.size() < MAX_ITEMS) {
                Map<String, String> values = row(reader);
                String id = field(values, "category_id");
                String title = field(values, "category_name");
                if (!id.isEmpty() && !title.isEmpty()) groups.add(new Group(id, title));
            }
            return groups;
        });
    }

    List<MediaItem> items(MediaItem.Kind kind, String groupId) throws Exception {
        return titles(kind, groupId, NO_TITLE_FILTER, MAX_ITEMS);
    }

    List<MediaItem> search(MediaItem.Kind kind, String query, int limit) throws Exception {
        String normalized = normalize(query == null ? "" : query);
        if (limit <= 0 || normalized.isEmpty()) return Collections.emptyList();
        return titles(kind, null, normalized.split(" "), limit);
    }

    private List<MediaItem> titles(MediaItem.Kind kind, String groupId, String[] tokens, int limit)
            throws Exception {
        return read(action(kind, false), "category_id", groupId, reader -> {
            List<MediaItem> found = new ArrayList<>();
            if (!beginArray(reader)) return found;
            while (reader.hasNext() && found.size() < limit) {
                checkInterrupted();
                Map<String, String> values = row(reader);
                MediaItem item = media(kind, values, "", "", "", tokens);
                if (item != null) found.add(item);
            }
            return found;
        });
    }

    Show series(String id) throws Exception {
        return read("get_series_info", "series_id", id, reader -> {
            Map<String, String> info = Collections.emptyMap();
            Map<String, String> seasonTitles = new LinkedHashMap<>();
            Map<String, List<MediaItem>> episodes = new LinkedHashMap<>();
            if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                reader.beginObject();
                while (reader.hasNext()) {
                    switch (reader.nextName()) {
                        case "info": info = row(reader); break;
                        case "seasons": readSeasonTitles(reader, seasonTitles); break;
                        case "episodes": readEpisodes(reader, id, episodes); break;
                        default: reader.skipValue();
                    }
                }
                reader.endObject();
            }
            String cover = artwork(info, "cover");
            List<Season> seasons = new ArrayList<>();
            for (Map.Entry<String, List<MediaItem>> entry : episodes.entrySet()) {
                String number = entry.getKey();
                String title = seasonTitles.get(number);
                List<MediaItem> ordered = entry.getValue();
                if (!cover.isEmpty()) {
                    for (int i = 0; i < ordered.size(); i++) {
                        MediaItem episode = ordered.get(i);
                        if (episode.image.isEmpty()) ordered.set(i, episode.withImage(cover));
                    }
                }
                Collections.sort(ordered, (a, b) -> compareNumbers(a.number, b.number));
                seasons.add(new Season(number, title == null ? "" : title, ordered));
            }
            Collections.sort(seasons, (a, b) -> compareNumbers(a.number, b.number));
            return new Show(field(info, "name"), cover, facts(info), seasons);
        });
    }

    MediaItem.Facts details(MediaItem item) throws Exception {
        boolean movie = item.kind == MediaItem.Kind.MOVIE;
        return read(movie ? "get_vod_info" : "get_series_info", movie ? "vod_id" : "series_id", item.id, reader -> {
            if (reader.peek() != JsonToken.BEGIN_OBJECT) return MediaItem.Facts.EMPTY;
            reader.beginObject();
            while (reader.hasNext()) {
                if ("info".equals(reader.nextName())) return facts(row(reader));
                reader.skipValue();
            }
            return MediaItem.Facts.EMPTY;
        });
    }

    List<Programme> guide(String channelId) throws Exception {
        return read("get_short_epg", "stream_id", channelId, reader -> {
            List<Programme> programmes = new ArrayList<>();
            if (reader.peek() != JsonToken.BEGIN_OBJECT) return programmes;
            reader.beginObject();
            while (reader.hasNext()) {
                if (!"epg_listings".equals(reader.nextName())) {
                    reader.skipValue();
                    continue;
                }
                if (!beginArray(reader)) return programmes;
                while (reader.hasNext() && programmes.size() < 2) {
                    Map<String, String> values = row(reader);
                    String title = decodeTitle(field(values, "title"));
                    if (!title.isEmpty()) {
                        programmes.add(new Programme(title, guideTime(values)));
                    }
                }
                return programmes;
            }
            return programmes;
        });
    }

    static byte[] fetchArtwork(String url) throws Exception {
        return open(url, ARTWORK_BYTES, true, input -> {
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) data.write(buffer, 0, count);
            return data.toByteArray();
        });
    }

    private <T> T read(String action, String param, String value, ReaderAction<T> consumer) throws Exception {
        Uri.Builder request = Uri.parse(source.url + "/player_api.php").buildUpon()
                .appendQueryParameter("username", source.user).appendQueryParameter("password", source.password);
        if (action != null) request.appendQueryParameter("action", action);
        if (param != null && value != null) request.appendQueryParameter(param, value);
        if ("get_short_epg".equals(action)) request.appendQueryParameter("limit", "2");
        return open(request.toString(), CATALOG_BYTES, false, input -> {
            try (JsonReader reader = new JsonReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
                return consumer.read(reader);
            }
        });
    }

    private static <T> T open(String address, int maxBytes, boolean artwork, InputAction<T> consumer)
            throws Exception {
        checkInterrupted();
        long deadline = artwork ? SystemClock.elapsedRealtime() + ARTWORK_TIMEOUT_MS : Long.MAX_VALUE;
        try {
            URL url = new URL(address);
            for (int redirects = 0; ; redirects++) {
                checkInterrupted();
                String protocol = url.getProtocol();
                if ((!protocol.equals("http") && !protocol.equals("https")) || url.getUserInfo() != null) {
                    throw new IOException("Unsupported server address");
                }
                HttpURLConnection connection = (HttpURLConnection) url.openConnection();
                try {
                    connection.setConnectTimeout(artwork ? timeRemaining(deadline, 4_000) : 8_000);
                    connection.setReadTimeout(artwork ? timeRemaining(deadline, 5_000) : 12_000);
                    connection.setInstanceFollowRedirects(false);
                    connection.setUseCaches(false);
                    connection.setRequestProperty("Accept", artwork ? "image/*" : "application/json, */*");
                    if (connection instanceof HttpsURLConnection) {
                        ((HttpsURLConnection) connection).setSSLSocketFactory(Tls.FACTORY);
                    }
                    int status = connection.getResponseCode();
                    if (artwork && redirects < ARTWORK_REDIRECTS && isArtworkRedirect(status)) {
                        String location = connection.getHeaderField("Location");
                        if (location != null && !location.trim().isEmpty()) {
                            URL next = new URL(url, location.trim());
                            if (!"https".equals(protocol) || "https".equals(next.getProtocol())) {
                                url = next;
                                continue;
                            }
                        }
                    }
                    if (status == 401 || status == 403) throw new IOException("Server denied access");
                    if (status < 200 || status >= 300) throw new IOException("Server returned HTTP " + status);
                    if (connection.getContentLength() > maxBytes) {
                        throw new IOException("Server response is too large");
                    }
                    try (InputStream body = new BoundedInput(connection.getInputStream(), maxBytes, deadline)) {
                        return consumer.read(body);
                    }
                } finally {
                    connection.disconnect();
                }
            }
        } catch (InterruptedIOException e) {
            throw new InterruptedIOException(Thread.currentThread().isInterrupted()
                    ? "Request interrupted" : "Server request timed out");
        } catch (javax.net.ssl.SSLException e) {
            throw new IOException("Secure connection failed");
        } catch (IOException | IllegalStateException e) {
            String message = e.getMessage();
            if ("Server denied access".equals(message) || "Server response is too large".equals(message)
                    || (message != null && message.matches("Server returned HTTP [0-9]{3}"))) {
                throw new IOException(message);
            }
            throw new IOException("Unable to read the server response");
        }
    }

    private static boolean isArtworkRedirect(int status) {
        return status == 301 || status == 302 || status == 303 || status == 307 || status == 308;
    }

    private static int timeRemaining(long deadline, int maximum) throws InterruptedIOException {
        long remaining = deadline - SystemClock.elapsedRealtime();
        if (remaining <= 0) throw new InterruptedIOException();
        return (int) Math.min(remaining, maximum);
    }

    private static final class Tls {
        static final SSLSocketFactory FACTORY = factory();

        private static SSLSocketFactory factory() {
            try {
                SSLContext context = SSLContext.getInstance("TLS", Conscrypt.newProvider());
                context.init(null, null, null);
                return context.getSocketFactory();
            } catch (java.security.GeneralSecurityException e) {
                throw new IllegalStateException("TLS could not start");
            }
        }
    }

    private static final class BoundedInput extends FilterInputStream {
        private final long deadline;
        private long remaining;

        BoundedInput(InputStream input, long maximum, long deadline) {
            super(input);
            remaining = maximum;
            this.deadline = deadline;
        }

        @Override public int read() throws IOException {
            checkInterrupted();
            if (deadline != Long.MAX_VALUE) timeRemaining(deadline, ARTWORK_TIMEOUT_MS);
            int value = in.read();
            if (value >= 0 && --remaining < 0) throw new IOException("Server response is too large");
            return value;
        }

        @Override public int read(byte[] buffer, int offset, int length) throws IOException {
            checkInterrupted();
            if (deadline != Long.MAX_VALUE) timeRemaining(deadline, ARTWORK_TIMEOUT_MS);
            int count = in.read(buffer, offset, (int) Math.min(length, remaining + 1));
            if (count > 0 && (remaining -= count) < 0) throw new IOException("Server response is too large");
            return count;
        }
    }

    private static void checkInterrupted() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
    }

    private static boolean beginArray(JsonReader reader) throws IOException {
        if (reader.peek() != JsonToken.BEGIN_ARRAY) {
            reader.skipValue();
            return false;
        }
        reader.beginArray();
        return true;
    }

    private static Map<String, String> row(JsonReader reader) throws IOException {
        Map<String, String> values = new LinkedHashMap<>();
        if (reader.peek() != JsonToken.BEGIN_OBJECT) {
            reader.skipValue();
            return values;
        }
        reader.beginObject();
        while (reader.hasNext()) {
            String name = reader.nextName();
            switch (reader.peek()) {
                case STRING: case NUMBER: values.put(name, reader.nextString()); break;
                case BOOLEAN: values.put(name, Boolean.toString(reader.nextBoolean())); break;
                case BEGIN_OBJECT:
                    if ("info".equals(name)) {
                        reader.beginObject();
                        while (reader.hasNext()) {
                            String key = reader.nextName();
                            if (reader.peek() == JsonToken.STRING || reader.peek() == JsonToken.NUMBER) {
                                switch (key) {
                                    case "movie_image":
                                        values.put(key, reader.nextString());
                                        continue;
                                    case "cover_big": case "cover": case "stream_icon":
                                    case "releasedate": case "release_date": case "releaseDate": case "year":
                                    case "rating": case "rating_5based": case "plot": case "description":
                                    case "plot_outline": case "cast": case "actors": case "actor":
                                        values.put("info." + key, reader.nextString());
                                        continue;
                                }
                            }
                            reader.skipValue();
                        }
                        reader.endObject();
                    } else reader.skipValue();
                    break;
                default: reader.skipValue();
            }
        }
        reader.endObject();
        return values;
    }

    private static String field(Map<String, String> values, String key) {
        String value = values.get(key);
        return value == null || "null".equalsIgnoreCase(value) ? "" : value.trim();
    }

    private static String info(Map<String, String> values, String... keys) {
        for (String key : keys) {
            String value = field(values, key);
            if (value.isEmpty()) value = field(values, "info." + key);
            if (!value.isEmpty() && !"N/A".equalsIgnoreCase(value)) return value;
        }
        return "";
    }

    private static MediaItem.Facts facts(Map<String, String> values) {
        String date = info(values, "releasedate", "release_date", "releaseDate", "year");
        String year = RELEASE_YEAR.matcher(date).find() ? date.substring(0, 4) : "";
        String rating = info(values, "rating");
        if (rating.isEmpty() || rating.matches("0+(\\.0+)?")) {
            rating = info(values, "rating_5based");
            if (rating.matches("0+(\\.0+)?")) rating = "";
            else if (!rating.isEmpty()) rating += "/5";
        }
        return new MediaItem.Facts(year, rating, info(values, "plot", "description", "plot_outline"),
                info(values, "cast", "actors", "actor"));
    }

    private MediaItem media(MediaItem.Kind kind, Map<String, String> values, String seriesId,
                            String season, String fallbackNumber, String[] titleFilter) {
        String idField = kind == MediaItem.Kind.SERIES ? "series_id"
                : kind == MediaItem.Kind.EPISODE ? "id" : "stream_id";
        String id = field(values, idField);
        String title = field(values, kind == MediaItem.Kind.EPISODE ? "title" : "name");
        String number = field(values, "episode_num");
        if (number.isEmpty()) number = fallbackNumber;
        if (title.isEmpty() && kind == MediaItem.Kind.EPISODE) title = field(values, "name");
        if (title.isEmpty() && !number.isEmpty()) title = number;
        if (id.isEmpty() || title.isEmpty() || !matches(title, titleFilter)) return null;
        String image = artwork(values, kind == MediaItem.Kind.SERIES ? "cover" : "stream_icon");
        String added = field(values, "added");
        if (added.isEmpty()) added = field(values, "last_modified");
        return new MediaItem(kind, id, title, image, field(values, "container_extension"),
                seriesId, season, number, numeric(added, 0),
                kind == MediaItem.Kind.LIVE ? MediaItem.Facts.EMPTY : facts(values));
    }

    private String artwork(Map<String, String> values, String primary) {
        String url = resolveArtwork(field(values, primary));
        if (!url.isEmpty()) return url;
        for (String key : ARTWORK_FALLBACKS) {
            if (key.equals(primary)) continue;
            url = resolveArtwork(field(values, key));
            if (!url.isEmpty()) return url;
        }
        return "";
    }

    private String resolveArtwork(String address) {
        if (address.isEmpty()) return "";
        try {
            URL url = new URL(new URL(source.url + "/"), address.replace("\\/", "/").replace(" ", "%20"));
            if (("http".equals(url.getProtocol()) || "https".equals(url.getProtocol()))
                    && !url.getHost().isEmpty() && url.getUserInfo() == null) {
                return url.toExternalForm();
            }
        } catch (MalformedURLException ignored) {
            // The next image field can still contain a usable address.
        }
        return "";
    }

    private static void readSeasonTitles(JsonReader reader, Map<String, String> titles) throws IOException {
        if (!beginArray(reader)) return;
        while (reader.hasNext()) {
            Map<String, String> values = row(reader);
            String number = field(values, "season_number");
            String title = field(values, "name");
            if (!number.isEmpty() && !title.isEmpty()) titles.put(number, title);
        }
        reader.endArray();
    }

    private void readEpisodes(JsonReader reader, String id, Map<String, List<MediaItem>> seasons)
            throws IOException {
        switch (reader.peek()) {
            case BEGIN_OBJECT:
                reader.beginObject();
                while (reader.hasNext()) {
                    String season = reader.nextName();
                    if (beginArray(reader)) {
                        while (reader.hasNext()) addEpisode(row(reader), id, season, seasons);
                        reader.endArray();
                    }
                }
                reader.endObject();
                break;
            case BEGIN_ARRAY:
                reader.beginArray();
                int index = 0;
                while (reader.hasNext()) {
                    if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                        reader.beginArray();
                        while (reader.hasNext()) addEpisode(row(reader), id, Integer.toString(index), seasons);
                        reader.endArray();
                    } else addEpisode(row(reader), id, "1", seasons);
                    index++;
                }
                reader.endArray();
                break;
            default: reader.skipValue();
        }
    }

    private void addEpisode(Map<String, String> values, String id, String fallbackSeason,
                            Map<String, List<MediaItem>> seasons) {
        String season = field(values, "season");
        if (season.isEmpty()) season = fallbackSeason;
        List<MediaItem> list = seasons.get(season);
        if (list == null) list = new ArrayList<>();
        MediaItem episode = media(MediaItem.Kind.EPISODE, values, id, season,
                Integer.toString(list.size() + 1), NO_TITLE_FILTER);
        if (episode != null) {
            list.add(episode);
            seasons.put(season, list);
        }
    }

    private static String guideTime(Map<String, String> values) {
        String start = field(values, "start");
        String end = field(values, "end");
        if (start.length() >= 16 && start.charAt(13) == ':') start = start.substring(11, 16);
        if (end.length() >= 16 && end.charAt(13) == ':') end = end.substring(11, 16);
        return start.isEmpty() ? end : end.isEmpty() ? start : start + " – " + end;
    }

    private static String decodeTitle(String title) {
        if (title.length() < 4 || !title.matches("[A-Za-z0-9+/]+={0,2}")) return title;
        try {
            String decoded = new String(Base64.decode(title, Base64.DEFAULT), StandardCharsets.UTF_8).trim();
            if (!decoded.isEmpty() && !decoded.matches("(?s).*[\\p{Cc}\\uFFFD].*")) return decoded;
        } catch (IllegalArgumentException ignored) {
            // Some providers send plain text.
        }
        return title;
    }

    private static String action(MediaItem.Kind kind, boolean groups) {
        switch (kind) {
            case LIVE: return groups ? "get_live_categories" : "get_live_streams";
            case MOVIE: return groups ? "get_vod_categories" : "get_vod_streams";
            case SERIES: return groups ? "get_series_categories" : "get_series";
            default: throw new IllegalArgumentException("Episodes are available through their series");
        }
    }

    private static boolean matches(String title, String[] tokens) {
        if (tokens.length == 0) return true;
        return containsTokens(normalize(title), tokens);
    }

    static boolean containsTokens(String normalized, String[] tokens) {
        for (String token : tokens) if (!normalized.contains(token)) return false;
        return true;
    }

    static String normalize(String value) {
        String folded = Normalizer.normalize(value, Normalizer.Form.NFKD).toLowerCase(Locale.ROOT);
        folded = DIACRITICS.matcher(folded).replaceAll("").replace('ى', 'ي').replace('ة', 'ه');
        return TOKEN_BOUNDARIES.matcher(folded).replaceAll(" ").trim();
    }

    private static int compareNumbers(String left, String right) {
        long a = numeric(left, Long.MAX_VALUE);
        long b = numeric(right, Long.MAX_VALUE);
        return a < b ? -1 : a > b ? 1 : left.compareTo(right);
    }

    private static long numeric(String value, long fallback) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private interface InputAction<T> { T read(InputStream input) throws Exception; }
    private interface ReaderAction<T> { T read(JsonReader reader) throws Exception; }

    static final class Group {
        final String id, title;
        Group(String id, String title) { this.id = id; this.title = title; }
    }

    static final class Show {
        final String title, image, description;
        final MediaItem.Facts facts;
        final List<Season> seasons;
        Show(String title, String image, MediaItem.Facts facts, List<Season> seasons) {
            this.title = title;
            this.image = image;
            this.description = facts.plot;
            this.facts = facts;
            this.seasons = seasons;
        }
    }

    static final class Season {
        final String number, title;
        final List<MediaItem> episodes;
        Season(String number, String title, List<MediaItem> episodes) {
            this.number = number;
            this.title = title;
            this.episodes = episodes;
        }
    }

    static final class Programme {
        final String title, time;
        Programme(String title, String time) { this.title = title; this.time = time; }
    }
}
