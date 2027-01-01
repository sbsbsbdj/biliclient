package com.RobinNotBad.BiliClient.util;

import android.annotation.SuppressLint;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkInfo;
import android.net.NetworkRequest;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.api.HistoryApi;
import com.RobinNotBad.BiliClient.api.PlaybackReportApi;
import com.RobinNotBad.BiliClient.helper.sql.LocalPlaybackStore;
import com.RobinNotBad.BiliClient.model.LocalPlaybackEvent;

import java.util.ArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class OfflinePlaybackReporter {
    private static final int BATCH_SIZE = 20;
    private static final long COMMIT_DELAY_MS = 1500L;
    private static final long COOLDOWN_DELAY_MS = 15000L;
    private static final long BETWEEN_BATCH_DELAY_MS = 400L;
    private static final long NETWORK_START_GRACE_MS = 1500L;

    private static final Object LOCK = new Object();
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static final ExecutorService SYNC_EXECUTOR =
            Executors.newSingleThreadExecutor(r -> {
                Thread thread = new Thread(r, "offline-playback-reporter");
                thread.setDaemon(true);
                return thread;
            });
    private static final Runnable DISPATCH_RUNNABLE = OfflinePlaybackReporter::dispatchSync;

    private static boolean running;
    private static boolean dispatchScheduled;
    private static boolean rerunRequested;
    private static boolean urgentRerun;
    private static long rerunDelayMs = Long.MAX_VALUE;
    private static long scheduledAtElapsed;
    private static long nextAllowedAtElapsed;
    private static int consecutiveFailures;
    private static long lastAccountMid = -1;
    private static long networkMonitorStartedAt = -1;
    private static volatile Object networkMonitor;
    private static BroadcastReceiver legacyReceiver;

    private OfflinePlaybackReporter() {
    }

    public static void startNetworkMonitor(Context context) {
        if (networkMonitor != null || legacyReceiver != null) return;
        networkMonitorStartedAt = SystemClock.elapsedRealtime();
        try {
            ConnectivityManager manager =
                    (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (manager == null) return;
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
                legacyReceiver = new BroadcastReceiver() {
                    @Override
                    public void onReceive(Context receiverContext, Intent intent) {
                        onNetworkAvailable();
                    }
                };
                context.registerReceiver(legacyReceiver,
                        new IntentFilter(ConnectivityManager.CONNECTIVITY_ACTION));
                return;
            }
            networkMonitor = NetworkMonitorApi21.start(manager);
        } catch (Exception ignored) {
            networkMonitor = null;
        }
    }

    public static void scheduleSync() {
        scheduleForApp(COMMIT_DELAY_MS);
    }

    public static void scheduleDelayed(long delayMs) {
        scheduleForApp(Math.max(0, delayMs));
    }

    private static void scheduleForApp(long delayMs) {
        if (!isEnabled()) return;
        long mid = SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0);
        if (mid <= 0) return;
        long now = SystemClock.elapsedRealtime();
        synchronized (LOCK) {
            if (lastAccountMid != mid) {
                lastAccountMid = mid;
                consecutiveFailures = 0;
                nextAllowedAtElapsed = 0;
                urgentRerun = true;
            }
            long target = Math.max(now + delayMs, nextAllowedAtElapsed);
            scheduleLocked(target, now);
        }
    }

    private static void onNetworkAvailable() {
        if (!isEnabled()) return;
        long mid = SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0);
        if (mid <= 0) return;
        long now = SystemClock.elapsedRealtime();
        long delayMs = 0;
        if (networkMonitorStartedAt > 0
                && now - networkMonitorStartedAt < NETWORK_START_GRACE_MS) {
            delayMs = NETWORK_START_GRACE_MS - (now - networkMonitorStartedAt);
        }
        synchronized (LOCK) {
            lastAccountMid = mid;
            consecutiveFailures = 0;
            nextAllowedAtElapsed = 0;
            urgentRerun = true;
            scheduleLocked(now + delayMs, now);
        }
    }

    private static void scheduleLocked(long targetElapsed, long nowElapsed) {
        if (running) {
            long delay = Math.max(0, targetElapsed - nowElapsed);
            if (!rerunRequested || delay < rerunDelayMs) {
                rerunRequested = true;
                rerunDelayMs = delay;
            }
            return;
        }
        if (dispatchScheduled) {
            if (scheduledAtElapsed <= targetElapsed) return;
            MAIN_HANDLER.removeCallbacks(DISPATCH_RUNNABLE);
        }
        urgentRerun = false;
        dispatchScheduled = true;
        scheduledAtElapsed = targetElapsed;
        MAIN_HANDLER.postDelayed(DISPATCH_RUNNABLE, Math.max(0, targetElapsed - nowElapsed));
    }

    private static void dispatchSync() {
        synchronized (LOCK) {
            dispatchScheduled = false;
            if (running) {
                scheduleLocked(SystemClock.elapsedRealtime(), SystemClock.elapsedRealtime());
                return;
            }
            running = true;
        }
        SYNC_EXECUTOR.execute(OfflinePlaybackReporter::runSync);
    }

    private static void runSync() {
        long nextDelayMs = -1;
        try {
            if (!isEnabled()) return;
            long mid = SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0);
            if (mid <= 0) return;
            if (!isNetworkAvailable(BiliTerminal.context)) {
                nextDelayMs = 30000L;
                return;
            }

            LocalPlaybackStore.flushPendingWrites();
            ArrayList<LocalPlaybackEvent> events =
                    LocalPlaybackStore.getPendingEvents(mid, BATCH_SIZE);
            if (events.isEmpty()) {
                if (isSameAccount(mid) && LocalPlaybackStore.hasPendingEvents(mid)) {
                    nextDelayMs = COOLDOWN_DELAY_MS;
                } else if (isSameAccount(mid)) {
                    synchronized (LOCK) {
                        consecutiveFailures = 0;
                    }
                    nextDelayMs = -1;
                }
                return;
            }

            boolean failedAny = false;
            for (LocalPlaybackEvent event : events) {
                if (!isSameAccount(mid) || !isEnabled()) return;
                if (syncEvent(event)) continue;
                failedAny = true;
            }

            LocalPlaybackStore.flushPendingWrites();
            if (!isSameAccount(mid) || !isEnabled()) return;

            boolean pending = LocalPlaybackStore.hasPendingEvents(mid);
            if (!pending) {
                synchronized (LOCK) {
                    consecutiveFailures = 0;
                }
                nextDelayMs = -1;
            } else if (failedAny) {
                nextDelayMs = retryDelayFor(incrementFailureCount());
            } else {
                synchronized (LOCK) {
                    consecutiveFailures = 0;
                }
                nextDelayMs = events.size() >= BATCH_SIZE
                        ? BETWEEN_BATCH_DELAY_MS : COOLDOWN_DELAY_MS;
            }
        } catch (Exception e) {
            Logu.w("OfflinePlayback", "sync failed, will retry: " + e);
            nextDelayMs = retryDelayFor(incrementFailureCount());
        } finally {
            completeRun(nextDelayMs);
        }
    }

    private static boolean syncEvent(LocalPlaybackEvent event) {
        try {
            if (!event.historyReported) {
                int historyCode = HistoryApi.reportHistory(event);
                if (historyCode != 0) {
                    LocalPlaybackStore.markEventFailure(
                            event.eventId, "history code=" + historyCode);
                    return false;
                }
                LocalPlaybackStore.markHistoryReported(event.eventId);
            }
            if (!event.clickReported) {
                int viewCode = PlaybackReportApi.reportView(event);
                if (viewCode != 0) {
                    LocalPlaybackStore.markEventFailure(
                            event.eventId, "view code=" + viewCode);
                    return false;
                }
                LocalPlaybackStore.markClickReported(event.eventId);
            }
            int heartbeatCode = PlaybackReportApi.reportHeartbeats(event);
            if (heartbeatCode != 0) {
                LocalPlaybackStore.markEventFailure(
                        event.eventId, "heartbeat code=" + heartbeatCode);
                return false;
            }
            LocalPlaybackStore.deleteEvent(event.eventId);
            return true;
        } catch (Exception e) {
            LocalPlaybackStore.markEventFailure(event.eventId, e.toString());
            return false;
        }
    }

    private static void completeRun(long nextDelayMs) {
        long now = SystemClock.elapsedRealtime();
        long targetElapsed = nextDelayMs >= 0 ? now + nextDelayMs : -1;
        synchronized (LOCK) {
            running = false;
            boolean rerun = rerunRequested;
            boolean urgent = urgentRerun;
            long queuedDelay = rerunDelayMs;
            rerunRequested = false;
            urgentRerun = false;
            rerunDelayMs = Long.MAX_VALUE;

            long finalDelay = nextDelayMs;
            if (rerun) {
                if (urgent || queuedDelay == 0) finalDelay = queuedDelay;
                else if (finalDelay < 0) finalDelay = queuedDelay;
                else finalDelay = Math.max(finalDelay, queuedDelay);
            }
            if (finalDelay < 0) {
                nextAllowedAtElapsed = 0;
                return;
            }
            long finalTarget = now + finalDelay;
            nextAllowedAtElapsed = finalDelay > 0 ? finalTarget : 0;
            scheduleLocked(finalTarget, now);
        }
    }

    private static int incrementFailureCount() {
        synchronized (LOCK) {
            consecutiveFailures = Math.min(consecutiveFailures + 1, 4);
            return consecutiveFailures;
        }
    }

    private static long retryDelayFor(int failures) {
        if (failures <= 1) return 30000L;
        if (failures == 2) return 120000L;
        if (failures == 3) return 300000L;
        return 900000L;
    }

    private static boolean isEnabled() {
        return SharedPreferencesUtil.getBoolean(
                SharedPreferencesUtil.OFFLINE_PLAYBACK_REPORT_ENABLE, true);
    }

    private static boolean isSameAccount(long mid) {
        return SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0) == mid;
    }

    @SuppressLint("NewApi")
    private static boolean isNetworkAvailable(Context context) {
        try {
            ConnectivityManager manager =
                    (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (manager == null) return false;
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
                NetworkInfo info = manager.getActiveNetworkInfo();
                return info != null && info.isConnected();
            }
            return NetworkMonitorApi21.isAvailable(manager);
        } catch (Exception e) {
            return false;
        }
    }

    @SuppressLint("NewApi")
    private static class NetworkMonitorApi21 {
        private static ConnectivityManager.NetworkCallback callback;

        static Object start(ConnectivityManager manager) {
            callback = new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network network) {
                    OfflinePlaybackReporter.onNetworkAvailable();
                }
            };
            manager.registerNetworkCallback(
                    new NetworkRequest.Builder().build(), callback);
            return callback;
        }

        static boolean isAvailable(ConnectivityManager manager) {
            Network[] networks = manager.getAllNetworks();
            if (networks == null) return false;
            for (Network network : networks) {
                NetworkInfo info = manager.getNetworkInfo(network);
                if (info != null && info.isConnected()) return true;
            }
            return false;
        }
    }
}
