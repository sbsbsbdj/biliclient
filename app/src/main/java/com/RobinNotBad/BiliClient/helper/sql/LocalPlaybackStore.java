package com.RobinNotBad.BiliClient.helper.sql;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.model.LocalEpisode;
import com.RobinNotBad.BiliClient.model.LocalPlaybackProgress;

import java.util.HashMap;
import java.util.Map;

public final class LocalPlaybackStore {
    private static volatile LocalPlaybackSqlHelper helper;

    private LocalPlaybackStore() {
    }

    private static LocalPlaybackSqlHelper getHelper() {
        if (helper == null) {
            synchronized (LocalPlaybackStore.class) {
                if (helper == null)
                    helper = new LocalPlaybackSqlHelper(BiliTerminal.context);
            }
        }
        return helper;
    }

    public static String progressKey(String cacheKey, LocalEpisode episode) {
        if (episode.aid > 0 && episode.cid > 0)
            return "online:" + episode.aid + ":" + episode.cid;
        return "local:" + cacheKey + ":" + episode.episodeKey;
    }

    public static Map<String, LocalPlaybackProgress> getAllProgress() {
        HashMap<String, LocalPlaybackProgress> result = new HashMap<>();
        SQLiteDatabase database = getHelper().getReadableDatabase();
        Cursor cursor = database.rawQuery(
                "select * from playback_progress", null);
        try {
            while (cursor.moveToNext()) {
                LocalPlaybackProgress progress = readProgress(cursor);
                result.put(progress.progressKey, progress);
            }
        } finally {
            cursor.close();
        }
        return result;
    }

    public static Map<String, LocalPlaybackProgress> getProgressForCache(
            String cacheKey) {
        HashMap<String, LocalPlaybackProgress> result = new HashMap<>();
        if (cacheKey == null || cacheKey.isEmpty()) return result;
        SQLiteDatabase database = getHelper().getReadableDatabase();
        Cursor cursor = database.rawQuery(
                "select * from playback_progress where cache_key=?",
                new String[]{cacheKey});
        try {
            while (cursor.moveToNext()) {
                LocalPlaybackProgress progress = readProgress(cursor);
                result.put(progress.episodeKey, progress);
            }
        } finally {
            cursor.close();
        }
        return result;
    }

    public static LocalPlaybackProgress getProgress(String progressKey) {
        if (progressKey == null || progressKey.isEmpty()) return null;
        SQLiteDatabase database = getHelper().getReadableDatabase();
        Cursor cursor = database.rawQuery(
                "select * from playback_progress " +
                        "where progress_key=? limit 1",
                new String[]{progressKey});
        try {
            return cursor.moveToFirst() ? readProgress(cursor) : null;
        } finally {
            cursor.close();
        }
    }

    public static void saveProgress(String progressKey, String cacheKey,
                                    LocalEpisode episode, long positionMs) {
        if (progressKey == null || progressKey.isEmpty()
                || positionMs < 0) return;
        long duration = episode.durationMs;
        boolean completed = duration > 0
                && (duration - positionMs
                <= Math.max(5000L, duration / 20L));
        if (completed) positionMs = 0;

        ContentValues values = new ContentValues();
        values.put("progress_key", progressKey);
        values.put("cache_key", cacheKey);
        values.put("episode_key", episode.episodeKey);
        values.put("aid", episode.aid);
        values.put("cid", episode.cid);
        values.put("position_ms", positionMs);
        values.put("duration_ms", duration);
        values.put("completed", completed ? 1 : 0);
        values.put("updated_at", System.currentTimeMillis());
        getHelper().getWritableDatabase().insertWithOnConflict(
                "playback_progress", null, values,
                SQLiteDatabase.CONFLICT_REPLACE);
    }

    public static void deleteProgress(String progressKey) {
        if (progressKey == null || progressKey.isEmpty()) return;
        getHelper().getWritableDatabase().delete(
                "playback_progress", "progress_key=?",
                new String[]{progressKey});
    }

    public static void deleteCacheProgress(String cacheKey) {
        if (cacheKey == null || cacheKey.isEmpty()) return;
        getHelper().getWritableDatabase().delete(
                "playback_progress", "cache_key=?",
                new String[]{cacheKey});
    }

    public static void deleteEpisodeProgress(String cacheKey,
                                             String episodeKey) {
        getHelper().getWritableDatabase().delete(
                "playback_progress", "cache_key=? and episode_key=?",
                new String[]{cacheKey, episodeKey});
    }

    private static LocalPlaybackProgress readProgress(Cursor cursor) {
        LocalPlaybackProgress progress = new LocalPlaybackProgress();
        progress.progressKey = cursor.getString(
                cursor.getColumnIndexOrThrow("progress_key"));
        progress.cacheKey = cursor.getString(
                cursor.getColumnIndexOrThrow("cache_key"));
        progress.episodeKey = cursor.getString(
                cursor.getColumnIndexOrThrow("episode_key"));
        progress.aid = cursor.getLong(
                cursor.getColumnIndexOrThrow("aid"));
        progress.cid = cursor.getLong(
                cursor.getColumnIndexOrThrow("cid"));
        progress.positionMs = cursor.getLong(
                cursor.getColumnIndexOrThrow("position_ms"));
        progress.durationMs = cursor.getLong(
                cursor.getColumnIndexOrThrow("duration_ms"));
        progress.completed = cursor.getInt(
                cursor.getColumnIndexOrThrow("completed")) != 0;
        progress.updatedAt = cursor.getLong(
                cursor.getColumnIndexOrThrow("updated_at"));
        return progress;
    }
}
