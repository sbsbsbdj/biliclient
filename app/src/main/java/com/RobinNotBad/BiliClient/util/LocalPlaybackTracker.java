package com.RobinNotBad.BiliClient.util;

import android.os.SystemClock;

import com.RobinNotBad.BiliClient.helper.sql.LocalPlaybackStore;
import com.RobinNotBad.BiliClient.model.LocalEpisode;
import com.RobinNotBad.BiliClient.model.LocalPlaybackEvent;
import com.RobinNotBad.BiliClient.model.LocalPlaybackProgress;

import java.util.UUID;

public class LocalPlaybackTracker {
    private final String progressKey;
    private final String cacheKey;
    private final LocalEpisode episode;
    private final long mid;
    private long sessionStartTs;
    private String sessionEventId = "";
    private long lastTickElapsed = -1;
    private long lastPositionMs;
    private long sessionWatchedMs;
    private long sessionMaxPositionMs;
    private long durationMs;
    private long lastProgressSave;
    private long lastEventSave;
    private boolean sessionActive;
    private boolean finished;

    public LocalPlaybackTracker(String progressKey, String cacheKey,
                                LocalEpisode episode, long mid) {
        this.progressKey = progressKey == null ? "" : progressKey;
        this.cacheKey = cacheKey == null ? "" : cacheKey;
        this.episode = episode;
        this.mid = mid;
        try {
            LocalPlaybackProgress progress =
                    LocalPlaybackStore.getProgress(this.progressKey);
            if (progress != null) {
                lastPositionMs = progress.positionMs;
                durationMs = progress.durationMs;
            }
        } catch (Exception ignored) {
            lastPositionMs = 0;
            durationMs = 0;
        }
    }

    public long getInitialPosition() {
        return Math.max(0, lastPositionMs);
    }

    public void onPlaybackTick(long positionMs, long durationMs) {
        if (finished) return;
        updateDuration(durationMs);
        ensureSession();
        long now = SystemClock.elapsedRealtime();
        if (lastTickElapsed >= 0 && positionMs + 2000 >= lastPositionMs) {
            sessionWatchedMs += Math.min(
                    1500L, Math.max(0L, now - lastTickElapsed));
        } else if (lastTickElapsed >= 0) {
            endSession(positionMs);
            ensureSession();
            now = SystemClock.elapsedRealtime();
        }
        lastTickElapsed = now;
        lastPositionMs = positionMs;
        sessionMaxPositionMs = Math.max(sessionMaxPositionMs, positionMs);

        if (now - lastProgressSave >= 5000) {
            persistProgress(positionMs);
            lastProgressSave = now;
        }
        if (now - lastEventSave >= 5000) {
            persistEvent(positionMs, true);
            lastEventSave = now;
        }
    }

    public void onSeek(long positionMs) {
        if (sessionActive) {
            persistEvent(lastPositionMs, false);
            sessionActive = false;
            OfflinePlaybackReporter.scheduleSync();
        }
        lastPositionMs = positionMs;
        lastTickElapsed = SystemClock.elapsedRealtime();
    }

    public void onPause(long positionMs, long durationMs) {
        if (finished) return;
        updateDuration(durationMs);
        persistProgress(positionMs);
        if (sessionActive) endSession(positionMs);
        lastPositionMs = positionMs;
        lastTickElapsed = -1;
    }

    public void onCompletion(long durationMs) {
        if (finished) return;
        updateDuration(durationMs);
        persistProgress(durationMs);
        if (sessionActive) endSession(durationMs);
        lastPositionMs = 0;
        lastTickElapsed = -1;
    }

    public void finish(long positionMs, long durationMs) {
        if (finished) return;
        updateDuration(durationMs);
        persistProgress(positionMs);
        if (sessionActive) endSession(positionMs);
        finished = true;
        OfflinePlaybackReporter.scheduleSync();
    }

    private void ensureSession() {
        if (sessionActive) return;
        sessionActive = true;
        sessionStartTs = System.currentTimeMillis() / 1000L;
        sessionEventId = Integer.toHexString(progressKey.hashCode())
                + ":" + UUID.randomUUID();
        sessionWatchedMs = 0;
        sessionMaxPositionMs = 0;
        lastTickElapsed = -1;
        lastEventSave = 0;
    }

    private void endSession(long positionMs) {
        if (!sessionActive) return;
        persistEvent(positionMs, false);
        sessionActive = false;
        OfflinePlaybackReporter.scheduleSync();
    }

    private void updateDuration(long durationMs) {
        if (durationMs > 0) this.durationMs = durationMs;
    }

    private void persistProgress(long positionMs) {
        if (progressKey.isEmpty()) return;
        episode.durationMs = durationMs;
        try {
            LocalPlaybackStore.saveProgress(
                    progressKey, cacheKey, episode, positionMs);
        } catch (Exception ignored) {
            // 播放进度保存失败不能影响视频播放。
        }
    }

    private void persistEvent(long positionMs, boolean active) {
        if (!SharedPreferencesUtil.getBoolean(
                SharedPreferencesUtil.OFFLINE_PLAYBACK_REPORT_ENABLE, true)
                || mid <= 0 || episode.aid <= 0 || episode.cid <= 0
                || sessionEventId.isEmpty())
            return;
        LocalPlaybackEvent event = new LocalPlaybackEvent();
        event.eventId = sessionEventId;
        event.accountMid = mid;
        event.aid = episode.aid;
        event.cid = episode.cid;
        event.startTs = sessionStartTs;
        event.positionSec = Math.max(0, positionMs / 1000L);
        event.watchedMs = sessionWatchedMs;
        event.partTitle = episode.title;
        event.videoDurationSec = Math.max(0, durationMs / 1000L);
        event.maxPlayProgressSec = Math.max(0,
                Math.max(sessionMaxPositionMs, positionMs) / 1000L);
        event.completed = durationMs > 0
                && (durationMs - positionMs
                <= Math.max(5000L, durationMs / 20L));
        event.createdAt = sessionStartTs * 1000L;
        event.updatedAt = System.currentTimeMillis();
        event.active = active;
        if (sessionWatchedMs >= 1000) {
            try {
                LocalPlaybackStore.upsertEvent(event);
            } catch (Exception ignored) {
                // 离线记录失败时仍保留本地播放进度。
            }
        }
    }
}
