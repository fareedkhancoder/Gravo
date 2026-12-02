package com.gravo.Meher.data.local;

import androidx.room.TypeConverter;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import java.lang.reflect.Type;
import java.util.Collections;
import java.util.List;
import java.util.Map;

public class ProductConverters {
    private static final Gson GSON = new Gson();

    @TypeConverter
    public static String fromStrings(List<String> value) {
        return value == null ? "[]" : GSON.toJson(value);
    }

    @TypeConverter
    public static List<String> toStrings(String value) {
        if (value == null || value.isEmpty()) return Collections.emptyList();
        Type type = new TypeToken<List<String>>() {}.getType();
        List<String> result = GSON.fromJson(value, type);
        return result == null ? Collections.emptyList() : result;
    }

    @TypeConverter
    public static String fromMap(Map<String, String> value) {
        return value == null ? "{}" : GSON.toJson(value);
    }

    @TypeConverter
    public static Map<String, String> toMap(String value) {
        if (value == null || value.isEmpty()) return Collections.emptyMap();
        Type type = new TypeToken<Map<String, String>>() {}.getType();
        Map<String, String> result = GSON.fromJson(value, type);
        return result == null ? Collections.emptyMap() : result;
    }

    public static String fromObjectMap(Map<String, Object> value) {
        return value == null ? "{}" : GSON.toJson(value);
    }

    public static Map<String, Object> toObjectMap(String value) {
        if (value == null || value.isEmpty()) return Collections.emptyMap();
        Type type = new TypeToken<Map<String, Object>>() {}.getType();
        Map<String, Object> result = GSON.fromJson(value, type);
        return result == null ? Collections.emptyMap() : result;
    }

    public static String fromDoubleMap(Map<String, Double> value) {
        return value == null ? "{}" : GSON.toJson(value);
    }

    public static Map<String, Double> toDoubleMap(String value) {
        if (value == null || value.isEmpty()) return Collections.emptyMap();
        Type type = new TypeToken<Map<String, Double>>() {}.getType();
        Map<String, Double> result = GSON.fromJson(value, type);
        return result == null ? Collections.emptyMap() : result;
    }
}