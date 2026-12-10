package com.portablecreator.stratumchroma.services;

/** What the store kept in localStorage: app-wide, never in the project (Rulers #65, Image processing #123). */
public interface Prefs {
    /** null when never set */
    String get(String key);

    void put(String key, String value);
}
