package com.RobinNotBad.BiliClient.util;

import android.os.SystemClock;

import com.RobinNotBad.BiliClient.helper.sql.LocalPlaybackStore;
import com.RobinNotBad.BiliClient.model.LocalEpisode;
import com.RobinNotBad.BiliClient.model.LocalPlaybackEvent;
import com.RobinNotBad.BiliClient.model.LocalPlaybackProgress;

import java.util.UUID;

public class LocalPlaybackTracker {
    private static final long COMMIT_INTERVAL_MS = 10000L;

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
    private long lastCommitElapsed;
    private boolean sessionActive;
    private boolean paused;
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
                lastPositionMs = Math.max(0, progress.positionMs);
                durationMs = Math.max(0, progress.durationMs);
            }
        } catch (Exception ignored) {
            lastPositionMs = 0;
            durationMs = 0;
        }
    }

    public synchronized long getInitialPosition() {
        return Math.max(0, lastPositionMs);
    }

    public synchronized void onPlaybackTick(long positionMs, long durationMs) {
        if (finished) return;
        positionMs = Math.max(0, positionMs);
        updateDuration(durationMs);
        boolean resumedFromPause = paused;
        paused = false;
        long now = SystemClock.elapsedRealtime();

        if (lastTickElapsed >= 0 && positionMs + 2000 < lastPositionMs) {
            if (sessionActive) {
                commitState(lastPositionMs, false);
                sessionActive = false;
                OfflinePlaybackReporter.scheduleSync();
            }
            ensureSession(now);
            lastTickElapsed = -1;
        } else {
            ensureSession(now);
            if (resumedFromPause) lastTickElapsed = now;
            if (lastTickElapsed >= 0) {
                sessionWatchedMs += Math.min(
                        1500L, Math.max(0L, now - lastTickElapsed));
            }
        }

        lastTickElapsed = now;
        lastPositionMs = positionMs;
        sessionMaxPositionMs = Math.max(sessionMaxPositionMs, positionMs);

        if (now - lastCommitElapsed >= COMMIT_INTERVAL_MS) {
            commitState(positionMs, true);
            lastCommitElapsed = now;
        }
    }

    public synchronized void onSeek(long positionMs) {
        if (finished) return;
        positionMs = Math.max(0, positionMs);
        if (sessionActive) {
            commitState(lastPositionMs, false);
            sessionActive = false;
            OfflinePlaybackReporter.scheduleSync();
        }
        persistProgress(positionMs);
        lastPositionMs = positionMs;
        sessionMaxPositionMs = positionMs;
        lastTickElapsed = SystemClock.elapsedRealtime();
        paused = false;
    }

    public synchronized void onPause(long positionMs, long durationMs) {
        if (finished || paused) return;
        positionMs = Math.max(0, positionMs);
        updateDuration(durationMs);
        if (sessionActive) {
            commitState(positionMs, false);
            sessionActive = false;
            OfflinePlaybackReporter.scheduleSync();
        } else {
            persistProgress(positionMs);
        }
        lastPositionMs = positionMs;
        lastTickElapsed = -1;
        paused = true;
    }

    public synchronized void onCompletion(long durationMs) {
        if (finished) return;
        updateDuration(durationMs);
        if (sessionActive) {
            commitState(this.durationMs, false);
            sessionActive = false;
            OfflinePlaybackReporter.scheduleSync();
        } else {
            persistProgress(this.durationMs);
        }
        lastPositionMs = 0;
        sessionMaxPositionMs = 0;
        lastTickElapsed = -1;
        paused = false;
    }

    public synchronized void finish(long positionMs, long durationMs) {
        if (finished) return;
        positionMs = Math.max(0, positionMs);
        updateDuration(durationMs);
        if (sessionActive) {
            commitState(positionMs, false);
            sessionActive = false;
            OfflinePlaybackReporter.scheduleSync();
        } else {
            persistProgress(positionMs);
        }
        lastPositionMs = positionMs;
        lastTickElapsed = -1;
        paused = true;
        finished = true;
    }

    private void ensureSession(long now) {
        if (sessionActive) return;
        sessionActive = true;
        sessionStartTs = System.currentTimeMillis() / 1000L;
        sessionEventId = Integer.toHexString(progressKey.hashCode())
                + ":" + UUID.randomUUID();
        sessionWatchedMs = 0;
        sessionMaxPositionMs = 0;
        lastTickElapsed = -1;
        lastCommitElapsed = now;
    }

    private void updateDuration(long durationMs) {
        if (durationMs > 0) this.durationMs = durationMs;
    }

    private void commitState(long positionMs, boolean active) {
        if (progressKey.isEmpty()) return;
        episode.durationMs = durationMs;
        LocalPlaybackEvent event = buildEvent(positionMs, active);
        try {
            if (event != null)
                LocalPlaybackStore.saveProgressAndEvent(
                        progressKey, cacheKey, episode, positionMs, event);
            else
                LocalPlaybackStore.saveProgress(
                        progressKey, cacheKey, episode, positionMs);
        } catch (Exception ignored) {
            // A storage failure must not interrupt video playback.
        }
    }

    private void persistProgress(long positionMs) {
        if (progressKey.isEmpty()) return;
        episode.durationMs = durationMs;
        try {
            LocalPlaybackStore.saveProgress(
                    progressKey, cacheKey, episode, positionMs);
        } catch (Exception ignored) {
            // A storage failure must not interrupt video playback.
        }
    }

    private LocalPlaybackEvent buildEvent(long positionMs, boolean active) {
        if (!sessionActive || sessionEventId.isEmpty()
                || !SharedPreferencesUtil.getBoolean(
                SharedPreferencesUtil.OFFLINE_PLAYBACK_REPORT_ENABLE, true)
                || mid <= 0 || episode.aid <= 0 || episode.cid <= 0
                || sessionWatchedMs < 1000)
            return null;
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
        return event;
    }
}
