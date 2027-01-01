package com.RobinNotBad.BiliClient.helper.sql;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.model.LocalEpisode;
import com.RobinNotBad.BiliClient.model.LocalPlaybackEvent;
import com.RobinNotBad.BiliClient.model.LocalPlaybackProgress;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

public final class LocalPlaybackStore {
    private static volatile LocalPlaybackSqlHelper helper;
    private static final Object STATE_LOCK = new Object();
    private static final HashMap<String, PendingWrite> PENDING_WRITES = new HashMap<>();
    private static final HashMap<String, LocalPlaybackProgress> LATEST_PROGRESS = new HashMap<>();
    private static final AtomicLong WRITE_SEQUENCE = new AtomicLong();
    private static volatile Thread writerThread;
    private static final ExecutorService WRITE_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "local-playback-writer");
        thread.setDaemon(true);
        writerThread = thread;
        return thread;
    });
    private static boolean drainScheduled;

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
        synchronized (STATE_LOCK) {
            result.putAll(LATEST_PROGRESS);
        }
        return result;
    }

    public static Map<String, LocalPlaybackProgress> getProgressForCache(String cacheKey) {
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
        synchronized (STATE_LOCK) {
            for (LocalPlaybackProgress progress : LATEST_PROGRESS.values()) {
                if (cacheKey.equals(progress.cacheKey))
                    result.put(progress.episodeKey, progress);
            }
        }
        return result;
    }

    public static LocalPlaybackProgress getProgress(String progressKey) {
        if (progressKey == null || progressKey.isEmpty()) return null;
        LocalPlaybackProgress latest;
        synchronized (STATE_LOCK) {
            latest = LATEST_PROGRESS.get(progressKey);
        }
        if (latest != null) return copyProgress(latest);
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
        if (progressKey == null || progressKey.isEmpty() || episode == null
                || positionMs < 0) return;
        enqueueProgressWrite(progressKey, cacheKey, episode, positionMs, null, false);
    }

    public static void saveProgressAndEvent(String progressKey, String cacheKey,
                                            LocalEpisode episode, long positionMs,
                                            LocalPlaybackEvent event) {
        if (progressKey == null || progressKey.isEmpty() || episode == null
                || positionMs < 0) return;
        enqueueProgressWrite(progressKey, cacheKey, episode, positionMs, event, true);
    }

    private static void enqueueProgressWrite(String progressKey, String cacheKey,
                                             LocalEpisode episode, long positionMs,
                                             LocalPlaybackEvent event, boolean combineEvent) {
        LocalPlaybackEvent eventCopy = combineEvent && isValidEvent(event)
                ? copyEvent(event) : null;
        PendingWrite write = new PendingWrite();
        write.kind = eventCopy == null ? WriteKind.PROGRESS : WriteKind.PROGRESS_AND_EVENT;
        write.progressKey = progressKey;
        write.cacheKey = cacheKey == null ? "" : cacheKey;
        write.episodeKey = episode.episodeKey == null ? "" : episode.episodeKey;
        write.aid = episode.aid;
        write.cid = episode.cid;
        write.durationMs = episode.durationMs;
        write.positionMs = positionMs;
        write.event = eventCopy;
        String writeKey = eventCopy == null
                ? "p:" + progressKey
                : "p:" + progressKey + "|e:" + eventCopy.eventId;
        enqueueCoalesced(writeKey, write, true);
    }

    public static void deleteProgress(final String progressKey) {
        if (progressKey == null || progressKey.isEmpty()) return;
        synchronized (STATE_LOCK) {
            final long sequence = WRITE_SEQUENCE.incrementAndGet();
            LATEST_PROGRESS.remove(progressKey);
            WRITE_EXECUTOR.execute(() -> {
                removePendingProgress(sequence, progressKey, null, null);
                getHelper().getWritableDatabase().delete(
                        "playback_progress", "progress_key=?",
                        new String[]{progressKey});
            });
        }
    }

    public static void deleteCacheProgress(final String cacheKey) {
        if (cacheKey == null || cacheKey.isEmpty()) return;
        synchronized (STATE_LOCK) {
            final long sequence = WRITE_SEQUENCE.incrementAndGet();
            ArrayList<String> removed = new ArrayList<>();
            for (Map.Entry<String, LocalPlaybackProgress> entry : LATEST_PROGRESS.entrySet()) {
                if (cacheKey.equals(entry.getValue().cacheKey))
                    removed.add(entry.getKey());
            }
            for (String key : removed) LATEST_PROGRESS.remove(key);
            WRITE_EXECUTOR.execute(() -> {
                removePendingProgress(sequence, null, cacheKey, null);
                getHelper().getWritableDatabase().delete(
                        "playback_progress", "cache_key=?",
                        new String[]{cacheKey});
            });
        }
    }

    public static void deleteEpisodeProgress(final String cacheKey,
                                             final String episodeKey) {
        if (cacheKey == null || episodeKey == null) return;
        synchronized (STATE_LOCK) {
            final long sequence = WRITE_SEQUENCE.incrementAndGet();
            ArrayList<String> removed = new ArrayList<>();
            for (Map.Entry<String, LocalPlaybackProgress> entry : LATEST_PROGRESS.entrySet()) {
                LocalPlaybackProgress progress = entry.getValue();
                if (cacheKey.equals(progress.cacheKey)
                        && episodeKey.equals(progress.episodeKey))
                    removed.add(entry.getKey());
            }
            for (String key : removed) LATEST_PROGRESS.remove(key);
            WRITE_EXECUTOR.execute(() -> {
                removePendingProgress(sequence, null, cacheKey, episodeKey);
                getHelper().getWritableDatabase().delete(
                        "playback_progress", "cache_key=? and episode_key=?",
                        new String[]{cacheKey, episodeKey});
            });
        }
    }

    public static void migrateLegacyProgress(String cacheKey,
                                             String episodeKey,
                                             long aid, long cid) {
        if (cacheKey == null || episodeKey == null || aid <= 0 || cid <= 0)
            return;
        final String oldKey = "local:" + cacheKey + ":" + episodeKey;
        final String newKey = "online:" + aid + ":" + cid;
        WRITE_EXECUTOR.execute(() -> {
            SQLiteDatabase database = getHelper().getWritableDatabase();
            database.beginTransaction();
            try {
                LocalPlaybackProgress oldProgress = readProgressByKey(database, oldKey);
                if (oldProgress == null) return;
                if (readProgressByKey(database, newKey) == null) {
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
                    database.insertWithOnConflict(
                            "playback_progress", null, values,
                            SQLiteDatabase.CONFLICT_REPLACE);
                }
                database.delete("playback_progress", "progress_key=?", new String[]{oldKey});
                database.setTransactionSuccessful();
            } finally {
                database.endTransaction();
            }
            synchronized (STATE_LOCK) {
                LocalPlaybackProgress oldLatest = LATEST_PROGRESS.remove(oldKey);
                if (oldLatest != null && !LATEST_PROGRESS.containsKey(newKey)) {
                    LocalPlaybackProgress migrated = copyProgress(oldLatest);
                    migrated.progressKey = newKey;
                    migrated.aid = aid;
                    migrated.cid = cid;
                    LATEST_PROGRESS.put(newKey, migrated);
                }
            }
        });
    }

    public static void upsertEvent(LocalPlaybackEvent event) {
        if (!isValidEvent(event)) return;
        PendingWrite write = new PendingWrite();
        write.kind = WriteKind.EVENT;
        write.event = copyEvent(event);
        enqueueCoalesced("e:" + event.eventId, write, false);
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

    public static void deleteEvent(final String eventId) {
        if (eventId == null || eventId.isEmpty()) return;
        synchronized (STATE_LOCK) {
            final long sequence = WRITE_SEQUENCE.incrementAndGet();
            WRITE_EXECUTOR.execute(() -> {
                synchronized (STATE_LOCK) {
                    ArrayList<String> keys = new ArrayList<>();
                    for (Map.Entry<String, PendingWrite> entry : PENDING_WRITES.entrySet()) {
                        PendingWrite write = entry.getValue();
                        if (write.sequence <= sequence && write.event != null
                                && eventId.equals(write.event.eventId))
                            keys.add(entry.getKey());
                    }
                    for (String key : keys) PENDING_WRITES.remove(key);
                }
                getHelper().getWritableDatabase().delete(
                        "playback_event", "event_id=?", new String[]{eventId});
            });
        }
    }

    public static void markEventFailure(String eventId, String reason) {
        if (eventId == null || eventId.isEmpty()) return;
        final String error = reason == null ? "" : reason;
        WRITE_EXECUTOR.execute(() -> getHelper().getWritableDatabase().execSQL(
                "update playback_event set retry_count=retry_count+1," +
                        "last_error=?,updated_at=? where event_id=?",
                new Object[]{error, System.currentTimeMillis(), eventId}));
    }

    public static void markClickReported(String eventId) {
        if (eventId == null || eventId.isEmpty()) return;
        WRITE_EXECUTOR.execute(() -> getHelper().getWritableDatabase().execSQL(
                "update playback_event set click_reported=1 where event_id=?",
                new Object[]{eventId}));
    }

    public static void markHistoryReported(String eventId) {
        if (eventId == null || eventId.isEmpty()) return;
        WRITE_EXECUTOR.execute(() -> getHelper().getWritableDatabase().execSQL(
                "update playback_event set history_reported=1 where event_id=?",
                new Object[]{eventId}));
    }

    public static void recoverInterruptedEvents() {
        recoverInterruptedEvents(null);
    }

    public static void recoverInterruptedEvents(Runnable callback) {
        WRITE_EXECUTOR.execute(() -> {
            try {
                getHelper().getWritableDatabase().execSQL(
                        "update playback_event set active=0 where active=1");
            } finally {
                if (callback != null) callback.run();
            }
        });
    }

    public static void flushPendingWrites() {
        final long targetSequence = WRITE_SEQUENCE.get();
        if (Thread.currentThread() == writerThread) {
            drainPendingUpTo(targetSequence);
            return;
        }
        final CountDownLatch latch = new CountDownLatch(1);
        WRITE_EXECUTOR.execute(() -> {
            try {
                drainPendingUpTo(targetSequence);
            } finally {
                latch.countDown();
            }
        });
        boolean interrupted = false;
        while (true) {
            try {
                latch.await();
                break;
            } catch (InterruptedException e) {
                interrupted = true;
            }
        }
        if (interrupted) Thread.currentThread().interrupt();
    }

    private static void enqueueCoalesced(String writeKey, PendingWrite write,
                                         boolean rememberProgress) {
        synchronized (STATE_LOCK) {
            write.sequence = WRITE_SEQUENCE.incrementAndGet();
            PENDING_WRITES.put(writeKey, write);
            if (rememberProgress) rememberProgressLocked(write);
            scheduleDrainLocked();
        }
    }

    private static void scheduleDrainLocked() {
        if (drainScheduled || PENDING_WRITES.isEmpty()) return;
        drainScheduled = true;
        final long sequenceLimit = WRITE_SEQUENCE.get();
        WRITE_EXECUTOR.execute(() -> drainPendingWrites(sequenceLimit));
    }

    private static void drainPendingWrites(long sequenceLimit) {
        ArrayList<PendingWrite> batch;
        synchronized (STATE_LOCK) {
            batch = takePendingLocked(sequenceLimit, null, null, null);
        }
        executeBatch(batch);
        synchronized (STATE_LOCK) {
            drainScheduled = false;
            if (!PENDING_WRITES.isEmpty()) scheduleDrainLocked();
        }
    }

    private static void drainPendingUpTo(long sequence) {
        ArrayList<PendingWrite> batch;
        synchronized (STATE_LOCK) {
            batch = takePendingLocked(sequence, null, null, null);
        }
        executeBatch(batch);
    }

    private static ArrayList<PendingWrite> takePendingLocked(
            long sequenceLimit, String progressKey, String cacheKey, String episodeKey) {
        ArrayList<String> keys = new ArrayList<>();
        for (Map.Entry<String, PendingWrite> entry : PENDING_WRITES.entrySet()) {
            PendingWrite write = entry.getValue();
            if (write.sequence > sequenceLimit) continue;
            if (progressKey != null && !progressKey.equals(write.progressKey)) continue;
            if (cacheKey != null && !cacheKey.equals(write.cacheKey)) continue;
            if (episodeKey != null && !episodeKey.equals(write.episodeKey)) continue;
            keys.add(entry.getKey());
        }
        ArrayList<PendingWrite> result = new ArrayList<>(keys.size());
        for (String key : keys) {
            PendingWrite write = PENDING_WRITES.remove(key);
            if (write != null) result.add(write);
        }
        Collections.sort(result, (left, right) ->
                left.sequence < right.sequence ? -1
                        : left.sequence == right.sequence ? 0 : 1);
        return result;
    }

    private static void removePendingProgress(long sequence, String progressKey,
                                              String cacheKey, String episodeKey) {
        synchronized (STATE_LOCK) {
            takePendingLocked(sequence, progressKey, cacheKey, episodeKey);
        }
    }

    private static void executeBatch(ArrayList<PendingWrite> batch) {
        for (PendingWrite write : batch) {
            try {
                if (write.kind == WriteKind.PROGRESS)
                    writeProgress(write, null);
                else if (write.kind == WriteKind.PROGRESS_AND_EVENT)
                    writeProgress(write, write.event);
                else if (write.event != null)
                    writeEvent(getHelper().getWritableDatabase(), write.event);
            } catch (Exception ignored) {
                // Playback must not be interrupted by a failed cache write.
            }
        }
    }

    private static void writeProgress(PendingWrite write, LocalPlaybackEvent event) {
        if (write.progressKey == null || write.progressKey.isEmpty()
                || write.positionMs < 0) return;
        long positionMs = write.positionMs;
        long duration = write.durationMs;
        boolean completed = duration > 0
                && (duration - positionMs <= Math.max(5000L, duration / 20L));
        if (completed) positionMs = 0;

        ContentValues values = new ContentValues();
        values.put("progress_key", write.progressKey);
        values.put("cache_key", write.cacheKey);
        values.put("episode_key", write.episodeKey);
        values.put("aid", write.aid);
        values.put("cid", write.cid);
        values.put("position_ms", positionMs);
        values.put("duration_ms", duration);
        values.put("completed", completed ? 1 : 0);
        values.put("updated_at", System.currentTimeMillis());

        SQLiteDatabase database = getHelper().getWritableDatabase();
        database.beginTransaction();
        try {
            database.insertWithOnConflict(
                    "playback_progress", null, values, SQLiteDatabase.CONFLICT_REPLACE);
            if (event != null) writeEvent(database, event);
            database.setTransactionSuccessful();
        } finally {
            database.endTransaction();
        }
    }

    private static void writeEvent(SQLiteDatabase database, LocalPlaybackEvent event) {
        if (database == null || !isValidEvent(event)) return;
        boolean clickReported = event.clickReported;
        boolean historyReported = event.historyReported;
        int retryCount = event.retryCount;
        String lastError = event.lastError;
        long createdAt = event.createdAt;
        Cursor cursor = database.rawQuery(
                "select click_reported,history_reported,retry_count,last_error,created_at " +
                        "from playback_event where event_id=? limit 1",
                new String[]{event.eventId});
        try {
            if (cursor.moveToFirst()) {
                clickReported = clickReported
                        || cursor.getInt(cursor.getColumnIndexOrThrow("click_reported")) != 0;
                historyReported = historyReported
                        || cursor.getInt(cursor.getColumnIndexOrThrow("history_reported")) != 0;
                retryCount = Math.max(retryCount,
                        cursor.getInt(cursor.getColumnIndexOrThrow("retry_count")));
                if (lastError == null || lastError.isEmpty())
                    lastError = cursor.getString(cursor.getColumnIndexOrThrow("last_error"));
                long oldCreatedAt = cursor.getLong(cursor.getColumnIndexOrThrow("created_at"));
                if (createdAt <= 0) createdAt = oldCreatedAt;
            }
        } finally {
            cursor.close();
        }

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
        values.put("click_reported", clickReported ? 1 : 0);
        values.put("history_reported", historyReported ? 1 : 0);
        values.put("created_at", createdAt);
        values.put("updated_at", System.currentTimeMillis());
        values.put("retry_count", retryCount);
        values.put("active", event.active ? 1 : 0);
        values.put("last_error", lastError == null ? "" : lastError);
        database.insertWithOnConflict(
                "playback_event", null, values, SQLiteDatabase.CONFLICT_REPLACE);
    }

    private static LocalPlaybackProgress readProgressByKey(
            SQLiteDatabase database, String progressKey) {
        Cursor cursor = database.rawQuery(
                "select * from playback_progress where progress_key=? limit 1",
                new String[]{progressKey});
        try {
            return cursor.moveToFirst() ? readProgress(cursor) : null;
        } finally {
            cursor.close();
        }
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

    private static void rememberProgressLocked(PendingWrite write) {
        LocalPlaybackProgress progress = new LocalPlaybackProgress();
        progress.progressKey = write.progressKey;
        progress.cacheKey = write.cacheKey;
        progress.episodeKey = write.episodeKey;
        progress.aid = write.aid;
        progress.cid = write.cid;
        progress.positionMs = write.positionMs;
        progress.durationMs = write.durationMs;
        progress.completed = write.durationMs > 0
                && (write.durationMs - write.positionMs
                <= Math.max(5000L, write.durationMs / 20L));
        if (progress.completed) progress.positionMs = 0;
        progress.updatedAt = System.currentTimeMillis();
        LATEST_PROGRESS.put(write.progressKey, progress);
    }

    private static LocalPlaybackProgress copyProgress(LocalPlaybackProgress source) {
        LocalPlaybackProgress copy = new LocalPlaybackProgress();
        copy.progressKey = source.progressKey;
        copy.cacheKey = source.cacheKey;
        copy.episodeKey = source.episodeKey;
        copy.aid = source.aid;
        copy.cid = source.cid;
        copy.positionMs = source.positionMs;
        copy.durationMs = source.durationMs;
        copy.completed = source.completed;
        copy.updatedAt = source.updatedAt;
        return copy;
    }

    private static boolean isValidEvent(LocalPlaybackEvent event) {
        return event != null && event.aid > 0 && event.cid > 0
                && event.accountMid > 0 && event.watchedMs >= 1000
                && event.eventId != null && !event.eventId.isEmpty();
    }

    private static LocalPlaybackEvent copyEvent(LocalPlaybackEvent source) {
        LocalPlaybackEvent copy = new LocalPlaybackEvent();
        copy.eventId = source.eventId;
        copy.accountMid = source.accountMid;
        copy.aid = source.aid;
        copy.cid = source.cid;
        copy.startTs = source.startTs;
        copy.positionSec = source.positionSec;
        copy.watchedMs = source.watchedMs;
        copy.partTitle = source.partTitle;
        copy.videoDurationSec = source.videoDurationSec;
        copy.maxPlayProgressSec = source.maxPlayProgressSec;
        copy.completed = source.completed;
        copy.clickReported = source.clickReported;
        copy.historyReported = source.historyReported;
        copy.createdAt = source.createdAt;
        copy.updatedAt = source.updatedAt;
        copy.retryCount = source.retryCount;
        copy.lastError = source.lastError;
        copy.active = source.active;
        return copy;
    }

    private enum WriteKind {
        PROGRESS,
        PROGRESS_AND_EVENT,
        EVENT
    }

    private static final class PendingWrite {
        long sequence;
        WriteKind kind;
        String progressKey;
        String cacheKey;
        String episodeKey;
        long aid;
        long cid;
        long positionMs;
        long durationMs;
        LocalPlaybackEvent event;
    }
}
