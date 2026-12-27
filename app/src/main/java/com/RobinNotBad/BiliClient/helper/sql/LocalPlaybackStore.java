package com.RobinNotBad.BiliClient.helper.sql;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.model.LocalEpisode;
import com.RobinNotBad.BiliClient.model.LocalPlaybackEvent;
import com.RobinNotBad.BiliClient.model.LocalPlaybackProgress;

import java.util.ArrayList;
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
        Cursor cursor = database.rawQuery("select * from playback_progress", null);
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
                "select * from playback_progress where progress_key=? limit 1",
                new String[]{progressKey});
        try {
            return cursor.moveToFirst() ? readProgress(cursor) : null;
        } finally {
            cursor.close();
        }
    }

    public static void saveProgress(String progressKey, String cacheKey,
                                    LocalEpisode episode, long positionMs) {
        if (progressKey == null || progressKey.isEmpty() || positionMs < 0) return;
        long duration = episode.durationMs;
        boolean completed = duration > 0
                && (duration - positionMs <= Math.max(5000L, duration / 20L));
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
                "playback_progress", null, values, SQLiteDatabase.CONFLICT_REPLACE);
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

    public static void deleteEpisodeProgress(String cacheKey, String episodeKey) {
        getHelper().getWritableDatabase().delete(
                "playback_progress", "cache_key=? and episode_key=?",
                new String[]{cacheKey, episodeKey});
    }

    public static void migrateLegacyProgress(String cacheKey,
                                             String episodeKey,
                                             long aid, long cid) {
        if (cacheKey == null || episodeKey == null || aid <= 0 || cid <= 0)
            return;
        String oldKey = "local:" + cacheKey + ":" + episodeKey;
        String newKey = "online:" + aid + ":" + cid;
        LocalPlaybackProgress oldProgress;
        try {
            oldProgress = getProgress(oldKey);
            if (oldProgress == null) return;
            if (getProgress(newKey) == null) {
                ContentValues values = new ContentValues();
                values.put("progress_key", newKey);
                values.put("cache_key", cacheKey);
                values.put("episode_key", episodeKey);
                values.put("aid", aid);
                values.put("cid", cid);
                values.put("position_ms", oldProgress.positionMs);
                values.put("duration_ms", oldProgress.durationMs);
                values.put("completed", oldProgress.completed ? 1 : 0);
                values.put("updated_at", oldProgress.updatedAt);
                getHelper().getWritableDatabase().insertWithOnConflict(
                        "playback_progress", null, values,
                        SQLiteDatabase.CONFLICT_REPLACE);
            }
            deleteProgress(oldKey);
        } catch (Exception ignored) {
        }
    }

    public static void upsertEvent(LocalPlaybackEvent event) {
        if (event == null || event.aid <= 0 || event.cid <= 0
                || event.accountMid <= 0 || event.watchedMs < 1000) return;
        ContentValues values = new ContentValues();
        values.put("event_id", event.eventId);
        values.put("account_mid", event.accountMid);
        values.put("aid", event.aid);
        values.put("cid", event.cid);
        values.put("start_ts", event.startTs);
        values.put("position_sec", event.positionSec);
        values.put("watched_ms", event.watchedMs);
        values.put("part_title", event.partTitle == null ? "" : event.partTitle);
        values.put("video_duration_sec", event.videoDurationSec);
        values.put("max_play_progress_sec", event.maxPlayProgressSec);
        values.put("completed", event.completed ? 1 : 0);
        values.put("click_reported", event.clickReported ? 1 : 0);
        values.put("history_reported", event.historyReported ? 1 : 0);
        values.put("created_at", event.createdAt);
        values.put("updated_at", System.currentTimeMillis());
        values.put("retry_count", event.retryCount);
        values.put("active", event.active ? 1 : 0);
        values.put("last_error", event.lastError);
        getHelper().getWritableDatabase().insertWithOnConflict(
                "playback_event", null, values, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public static ArrayList<LocalPlaybackEvent> getPendingEvents(long accountMid, int limit) {
        ArrayList<LocalPlaybackEvent> events = new ArrayList<>();
        SQLiteDatabase database = getHelper().getReadableDatabase();
        Cursor cursor = database.rawQuery(
                "select * from playback_event where account_mid=? and active=0 " +
                        "and updated_at + case " +
                        "when retry_count<=0 then 15000 " +
                        "when retry_count=1 then 30000 " +
                        "when retry_count=2 then 60000 " +
                        "when retry_count=3 then 120000 " +
                        "when retry_count=4 then 240000 " +
                        "else 300000 end <= ? " +
                        "order by updated_at limit ?",
                new String[]{String.valueOf(accountMid),
                        String.valueOf(System.currentTimeMillis()),
                        String.valueOf(limit)});
        try {
            while (cursor.moveToNext()) events.add(readEvent(cursor));
        } finally {
            cursor.close();
        }
        return events;
    }

    public static boolean hasPendingEvents(long accountMid) {
        SQLiteDatabase database = getHelper().getReadableDatabase();
        Cursor cursor = database.rawQuery(
                "select 1 from playback_event where account_mid=? and active=0 limit 1",
                new String[]{String.valueOf(accountMid)});
        try {
            return cursor.moveToFirst();
        } finally {
            cursor.close();
        }
    }

    public static void deleteEvent(String eventId) {
        getHelper().getWritableDatabase().delete(
                "playback_event", "event_id=?", new String[]{eventId});
    }

    public static void markEventFailure(String eventId, String reason) {
        SQLiteDatabase database = getHelper().getWritableDatabase();
        database.execSQL("update playback_event set retry_count=retry_count+1," +
                        "last_error=?,updated_at=? where event_id=?",
                new Object[]{reason == null ? "" : reason,
                        System.currentTimeMillis(), eventId});
    }

    public static void markClickReported(String eventId) {
        getHelper().getWritableDatabase().execSQL(
                "update playback_event set click_reported=1 where event_id=?",
                new Object[]{eventId});
    }

    public static void markHistoryReported(String eventId) {
        getHelper().getWritableDatabase().execSQL(
                "update playback_event set history_reported=1 where event_id=?",
                new Object[]{eventId});
    }

    private static LocalPlaybackProgress readProgress(Cursor cursor) {
        LocalPlaybackProgress progress = new LocalPlaybackProgress();
        progress.progressKey = cursor.getString(cursor.getColumnIndexOrThrow("progress_key"));
        progress.cacheKey = cursor.getString(cursor.getColumnIndexOrThrow("cache_key"));
        progress.episodeKey = cursor.getString(cursor.getColumnIndexOrThrow("episode_key"));
        progress.aid = cursor.getLong(cursor.getColumnIndexOrThrow("aid"));
        progress.cid = cursor.getLong(cursor.getColumnIndexOrThrow("cid"));
        progress.positionMs = cursor.getLong(cursor.getColumnIndexOrThrow("position_ms"));
        progress.durationMs = cursor.getLong(cursor.getColumnIndexOrThrow("duration_ms"));
        progress.completed = cursor.getInt(cursor.getColumnIndexOrThrow("completed")) != 0;
        progress.updatedAt = cursor.getLong(cursor.getColumnIndexOrThrow("updated_at"));
        return progress;
    }

    private static LocalPlaybackEvent readEvent(Cursor cursor) {
        LocalPlaybackEvent event = new LocalPlaybackEvent();
        event.eventId = cursor.getString(cursor.getColumnIndexOrThrow("event_id"));
        event.accountMid = cursor.getLong(cursor.getColumnIndexOrThrow("account_mid"));
        event.aid = cursor.getLong(cursor.getColumnIndexOrThrow("aid"));
        event.cid = cursor.getLong(cursor.getColumnIndexOrThrow("cid"));
        event.startTs = cursor.getLong(cursor.getColumnIndexOrThrow("start_ts"));
        event.positionSec = cursor.getLong(cursor.getColumnIndexOrThrow("position_sec"));
        event.watchedMs = cursor.getLong(cursor.getColumnIndexOrThrow("watched_ms"));
        event.partTitle = cursor.getString(cursor.getColumnIndexOrThrow("part_title"));
        event.videoDurationSec = cursor.getLong(
                cursor.getColumnIndexOrThrow("video_duration_sec"));
        event.maxPlayProgressSec = cursor.getLong(
                cursor.getColumnIndexOrThrow("max_play_progress_sec"));
        event.completed = cursor.getInt(cursor.getColumnIndexOrThrow("completed")) != 0;
        event.clickReported = cursor.getInt(
                cursor.getColumnIndexOrThrow("click_reported")) != 0;
        event.historyReported = cursor.getInt(
                cursor.getColumnIndexOrThrow("history_reported")) != 0;
        event.createdAt = cursor.getLong(cursor.getColumnIndexOrThrow("created_at"));
        event.updatedAt = cursor.getLong(cursor.getColumnIndexOrThrow("updated_at"));
        event.retryCount = cursor.getInt(cursor.getColumnIndexOrThrow("retry_count"));
        event.active = cursor.getInt(cursor.getColumnIndexOrThrow("active")) != 0;
        event.lastError = cursor.getString(cursor.getColumnIndexOrThrow("last_error"));
        return event;
    }

    public static void recoverInterruptedEvents() {
        getHelper().getWritableDatabase().execSQL(
                "update playback_event set active=0 where active=1");
    }
}
