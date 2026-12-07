package com.egtv.one;

enum Section {
    LIVE("Live TV", MediaItem.Kind.LIVE),
    MOVIES("Movies", MediaItem.Kind.MOVIE),
    SERIES("Series", MediaItem.Kind.SERIES),
    SEARCH("Search", null),
    FAVORITES("Favorites", null),
    CONTINUE("Continue watching", null),
    SEASONS("Seasons", null);

    final String label;
    final MediaItem.Kind kind;

    Section(String label, MediaItem.Kind kind) {
        this.label = label;
        this.kind = kind;
    }

    static Section read(String name) {
        if (name == null) return LIVE;
        try {
            return valueOf(name);
        } catch (IllegalArgumentException ignored) {
            return LIVE;
        }
    }

    static String label(MediaItem.Kind kind) {
        switch (kind) {
            case LIVE: return "Live TV";
            case MOVIE: return "Movie";
            case SERIES: return "Series";
            default: return "Episode";
        }
    }
}
