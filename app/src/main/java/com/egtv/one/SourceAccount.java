package com.egtv.one;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;

import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class SourceAccount {
    private static final String PREFS = "source_account";
    final String url;
    final String user;
    final String password;

    SourceAccount(String url, String user, String password) {
        this.url = normalizeUrl(url);
        this.user = required(user);
        this.password = required(password);
    }

    static final class Fields {
        final String server;
        final String username;
        final String password;

        Fields(String server, String username, String password) {
            this.server = server.trim();
            this.username = username.trim();
            this.password = password.trim();
        }

        boolean hasValues() {
            return !server.isEmpty() && !username.isEmpty() && !password.isEmpty();
        }
    }

    static Fields readDocument(byte[] document) {
        Charset encoding = StandardCharsets.UTF_8;
        if (document.length >= 2
                && ((document[0] == (byte) 0xff && document[1] == (byte) 0xfe)
                || (document[0] == (byte) 0xfe && document[1] == (byte) 0xff))) {
            encoding = StandardCharsets.UTF_16;
        } else if (document.length >= 4) {
            if (document[1] == 0 && document[3] == 0) {
                encoding = StandardCharsets.UTF_16LE;
            } else if (document[0] == 0 && document[2] == 0) {
                encoding = StandardCharsets.UTF_16BE;
            }
        }
        try {
            return readFields(encoding.newDecoder().decode(ByteBuffer.wrap(document)).toString());
        } catch (CharacterCodingException invalidText) {
            throw new IllegalArgumentException("Account text must be UTF-8 or UTF-16", invalidText);
        }
    }

    private static Fields readFields(String text) {
        String[] lines = text.replaceFirst("^\\uFEFF", "").trim().split("\\r?\\n|\\r");
        if (lines.length == 3 && lines[0].trim().matches("(?i)https?://.*")) {
            return new Fields(lines[0], lines[1], lines[2]);
        }
        String server = null;
        String username = null;
        String password = null;
        List<String> plain = new ArrayList<>(3);
        for (String row : lines) {
            String line = row.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            int colon = line.indexOf(':');
            int equals = line.indexOf('=');
            int separator = colon < 0 ? equals : equals < 0 ? colon : Math.min(colon, equals);
            if (separator < 0) {
                plain.add(line);
                continue;
            }
            String label = line.substring(0, separator).trim().toLowerCase(Locale.ROOT);
            String value = line.substring(separator + 1).trim();
            switch (label) {
                case "server":
                case "url":
                case "host":
                case "سيرفر":
                case "السيرفر":
                    server = value;
                    break;
                case "username":
                case "user":
                case "مستخدم":
                case "المستخدم":
                    username = value;
                    break;
                case "password":
                case "pass":
                case "باسورد":
                case "كلمة المرور":
                    password = value;
                    break;
                default:
                    plain.add(line);
            }
        }
        if (server != null && username != null && password != null) {
            return new Fields(server, username, password);
        }
        if (server == null && username == null && password == null && plain.size() == 3) {
            return new Fields(plain.get(0), plain.get(1), plain.get(2));
        }
        throw new IllegalArgumentException("Account text must contain server, username and password");
    }

    static SourceAccount load(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        try {
            return new SourceAccount(prefs.getString("url", null), prefs.getString("user", null),
                    prefs.getString("password", null));
        } catch (IllegalArgumentException | ClassCastException ignored) {
            return null;
        }
    }

    void save(Context context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("url", url).putString("user", user).putString("password", password).apply();
    }

    static void clear(Context context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply();
    }

    String key() {
        return digest(url + "\n" + user);
    }

    static String digest(String text) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8));
            char[] hex = "0123456789abcdef".toCharArray();
            StringBuilder key = new StringBuilder(hash.length * 2);
            for (byte value : hash) key.append(hex[(value & 255) >>> 4]).append(hex[value & 15]);
            return key.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    String stream(MediaItem item, boolean hls) {
        String type;
        String extension;
        switch (item.kind) {
            case LIVE: type = "live"; extension = hls ? "m3u8" : "ts"; break;
            case MOVIE: type = "movie"; extension = videoExtension(item.extension); break;
            case EPISODE: type = "series"; extension = videoExtension(item.extension); break;
            default: throw new IllegalArgumentException("Select an episode to play this series");
        }
        return url + "/" + type + "/" + pathSegment(user) + "/" + pathSegment(password)
                + "/" + Uri.encode(item.id) + "." + extension;
    }

    private static String pathSegment(String value) {
        if (".".equals(value)) return "%2E";
        if ("..".equals(value)) return "%2E%2E";
        return Uri.encode(value);
    }

    private static String videoExtension(String value) {
        return value != null && value.matches("[A-Za-z0-9]{1,12}") ? value : "mp4";
    }

    private static String required(String value) {
        if (value == null || value.trim().isEmpty() || value.matches("(?s).*[\\x00-\\x1f\\x7f].*")) {
            throw new IllegalArgumentException("Server, username and password are required");
        }
        return value.trim();
    }

    private static String normalizeUrl(String value) {
        String server = required(value);
        if (!server.contains("://")) server = "http://" + server;
        try {
            URI parsed = new URI(server).normalize();
            String scheme = parsed.getScheme().toLowerCase(Locale.ROOT);
            if (("http".equals(scheme) || "https".equals(scheme)) && parsed.getHost() != null
                    && parsed.getRawUserInfo() == null && parsed.getRawQuery() == null
                    && parsed.getRawFragment() == null && parsed.getPort() <= 65535 && parsed.getPort() != 0) {
                String path = parsed.getRawPath().replaceFirst("/+$", "");
                if (path.endsWith("/player_api.php")) path = path.substring(0, path.length() - 15);
                int port = parsed.getPort();
                boolean defaultPort = port == -1 || ("http".equals(scheme) && port == 80)
                        || ("https".equals(scheme) && port == 443);
                return scheme + "://" + parsed.getHost().toLowerCase(Locale.ROOT)
                        + (defaultPort ? "" : ":" + port) + path;
            }
        } catch (java.net.URISyntaxException ignored) {
            // Keep invalid account values out of errors.
        }
        throw new IllegalArgumentException("Enter a valid HTTP or HTTPS server URL");
    }
}
