package com.RobinNotBad.BiliClient.util;

import android.os.SystemClock;

import com.RobinNotBad.BiliClient.helper.sql.LocalPlaybackStore;
import com.RobinNotBad.BiliClient.model.LocalEpisode;
import com.RobinNotBad.BiliClient.model.LocalPlaybackProgress;

public class LocalPlaybackTracker {
    private final String progressKey;
    private final String cacheKey;
    private final LocalEpisode episode;
    private long lastPositionMs;
    private long durationMs;
    private long lastProgressSave;
    private boolean finished;

    public LocalPlaybackTracker(String progressKey, String cacheKey,
                                LocalEpisode episode) {
        this.progressKey = progressKey == null ? "" : progressKey;
        this.cacheKey = cacheKey == null ? "" : cacheKey;
        this.episode = episode;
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
        lastPositionMs = positionMs;
        long now = SystemClock.elapsedRealtime();
        if (now - lastProgressSave >= 5000) {
            persistProgress(positionMs);
            lastProgressSave = now;
        }
    }

    public void onSeek(long positionMs) {
        lastPositionMs = positionMs;
    }

    public void onPause(long positionMs, long durationMs) {
        if (finished) return;
        updateDuration(durationMs);
        persistProgress(positionMs);
        lastPositionMs = positionMs;
    }

    public void onCompletion(long durationMs) {
        if (finished) return;
        updateDuration(durationMs);
        persistProgress(durationMs);
        lastPositionMs = 0;
    }

    public void finish(long positionMs, long durationMs) {
        if (finished) return;
        updateDuration(durationMs);
        persistProgress(positionMs);
        finished = true;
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
            // 进度保存失败不能影响内置播放器继续播放。
        }
    }
}
