package com.akylas.enforcedoze;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;

import androidx.preference.PreferenceManager;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Exports and imports the app preferences (settings, doze tunables, block lists...) as a JSON file.
 */
public class SettingsBackup {
    public static final String DEFAULT_FILE_NAME = "enforcedoze_settings.json";
    public static final String MIME_TYPE = "application/json";

    private static final int FORMAT_VERSION = 1;
    private static final String KEY_APP = "app";
    private static final String KEY_VERSION = "version";
    private static final String KEY_PREFS = "prefs";
    private static final String KEY_TYPE = "type";
    private static final String KEY_VALUE = "value";

    private static final String TYPE_BOOLEAN = "boolean";
    private static final String TYPE_INT = "int";
    private static final String TYPE_LONG = "long";
    private static final String TYPE_FLOAT = "float";
    private static final String TYPE_STRING = "string";
    private static final String TYPE_STRING_SET = "stringSet";

    // runtime state and statistics, not user settings
    private static final Set<String> EXCLUDED_KEYS = new HashSet<>(Arrays.asList(
            "serviceEnabled",
            "isSuAvailable",
            "dozeUsageData",
            "dozeUsageDataNew",
            "dozeUsageDataAdvanced"
    ));

    public static class InvalidBackupException extends Exception {
        public InvalidBackupException(String message) {
            super(message);
        }
    }

    public static void export(Context context, Uri uri) throws IOException, JSONException {
        SharedPreferences preferences = PreferenceManager.getDefaultSharedPreferences(context);
        JSONObject prefs = new JSONObject();
        for (Map.Entry<String, ?> entry : preferences.getAll().entrySet()) {
            JSONObject item = toJson(entry.getValue());
            if (!EXCLUDED_KEYS.contains(entry.getKey()) && item != null) {
                prefs.put(entry.getKey(), item);
            }
        }
        JSONObject root = new JSONObject();
        root.put(KEY_APP, context.getPackageName());
        root.put(KEY_VERSION, FORMAT_VERSION);
        root.put(KEY_PREFS, prefs);

        try (OutputStream out = context.getContentResolver().openOutputStream(uri, "wt")) {
            if (out == null) {
                throw new IOException("Unable to open " + uri);
            }
            out.write(root.toString(2).getBytes(StandardCharsets.UTF_8));
        }
    }

    /**
     * Replaces the current settings with the ones from the backup.
     *
     * @return the number of restored settings
     */
    public static int restore(Context context, Uri uri) throws IOException, JSONException, InvalidBackupException {
        JSONObject root = new JSONObject(readText(context, uri));
        if (!context.getPackageName().equals(root.optString(KEY_APP))) {
            throw new InvalidBackupException("Not an EnforceDoze backup");
        }
        if (root.optInt(KEY_VERSION, 0) > FORMAT_VERSION) {
            throw new InvalidBackupException("Backup created by a newer version");
        }
        JSONObject prefs = root.getJSONObject(KEY_PREFS);

        // parse everything first so a broken file does not leave settings half restored
        SharedPreferences preferences = PreferenceManager.getDefaultSharedPreferences(context);
        SharedPreferences.Editor editor = preferences.edit();
        // keep runtime state and statistics of the current install
        for (String key : preferences.getAll().keySet()) {
            if (!EXCLUDED_KEYS.contains(key)) {
                editor.remove(key);
            }
        }
        int count = 0;
        Iterator<String> keys = prefs.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            if (EXCLUDED_KEYS.contains(key)) {
                continue;
            }
            putValue(editor, key, prefs.getJSONObject(key));
            count++;
        }
        if (!editor.commit()) {
            throw new IOException("Unable to save settings");
        }
        return count;
    }

    private static String readText(Context context, Uri uri) throws IOException {
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            if (in == null) {
                throw new IOException("Unable to open " + uri);
            }
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int read;
            while ((read = in.read(chunk)) != -1) {
                buffer.write(chunk, 0, read);
            }
            return buffer.toString(StandardCharsets.UTF_8.name());
        }
    }

    private static JSONObject toJson(Object value) throws JSONException {
        String type;
        Object jsonValue = value;
        if (value instanceof Boolean) {
            type = TYPE_BOOLEAN;
        } else if (value instanceof Integer) {
            type = TYPE_INT;
        } else if (value instanceof Long) {
            type = TYPE_LONG;
        } else if (value instanceof Float) {
            type = TYPE_FLOAT;
            jsonValue = ((Float) value).doubleValue();
        } else if (value instanceof String) {
            type = TYPE_STRING;
        } else if (value instanceof Set) {
            type = TYPE_STRING_SET;
            JSONArray array = new JSONArray();
            for (Object item : new TreeSet<>((Set<String>) value)) {
                array.put(item);
            }
            jsonValue = array;
        } else {
            return null;
        }
        return new JSONObject().put(KEY_TYPE, type).put(KEY_VALUE, jsonValue);
    }

    private static void putValue(SharedPreferences.Editor editor, String key, JSONObject item) throws JSONException, InvalidBackupException {
        String type = item.getString(KEY_TYPE);
        switch (type) {
            case TYPE_BOOLEAN:
                editor.putBoolean(key, item.getBoolean(KEY_VALUE));
                break;
            case TYPE_INT:
                editor.putInt(key, item.getInt(KEY_VALUE));
                break;
            case TYPE_LONG:
                editor.putLong(key, item.getLong(KEY_VALUE));
                break;
            case TYPE_FLOAT:
                editor.putFloat(key, (float) item.getDouble(KEY_VALUE));
                break;
            case TYPE_STRING:
                editor.putString(key, item.getString(KEY_VALUE));
                break;
            case TYPE_STRING_SET:
                JSONArray array = item.getJSONArray(KEY_VALUE);
                Set<String> set = new HashSet<>();
                for (int i = 0; i < array.length(); i++) {
                    set.add(array.getString(i));
                }
                editor.putStringSet(key, set);
                break;
            default:
                throw new InvalidBackupException("Unknown type " + type + " for " + key);
        }
    }
}
