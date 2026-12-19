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

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.api.HistoryApi;
import com.RobinNotBad.BiliClient.api.PlaybackReportApi;
import com.RobinNotBad.BiliClient.helper.sql.LocalPlaybackStore;
import com.RobinNotBad.BiliClient.model.LocalPlaybackEvent;

import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

public final class OfflinePlaybackReporter {
    private static final AtomicBoolean SYNCING = new AtomicBoolean(false);
    private static final AtomicBoolean RETRY_SCHEDULED = new AtomicBoolean(false);
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static Object networkMonitor;
    private static BroadcastReceiver legacyReceiver;

    private OfflinePlaybackReporter() {
    }

    public static void startNetworkMonitor(Context context) {
        if (networkMonitor != null || legacyReceiver != null) return;
        try {
            ConnectivityManager manager =
                    (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (manager == null) return;
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
                legacyReceiver = new BroadcastReceiver() {
                    @Override
                    public void onReceive(Context receiverContext, Intent intent) {
                        scheduleSync();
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
        if (!SharedPreferencesUtil.getBoolean(
                SharedPreferencesUtil.OFFLINE_PLAYBACK_REPORT_ENABLE, true))
            return;
        long mid = SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0);
        if (mid <= 0 || !isNetworkAvailable(BiliTerminal.context)) return;
        if (!SYNCING.compareAndSet(false, true)) return;
        CenterThreadPool.run(() -> {
            try {
                syncPending(mid);
            } catch (Exception e) {
                Logu.w("离线观看", "同步失败，稍后重试：" + e);
            } finally {
                SYNCING.set(false);
                try {
                    if (SharedPreferencesUtil.getLong(
                            SharedPreferencesUtil.mid, 0) == mid
                            && LocalPlaybackStore.hasPendingEvents(mid))
                        scheduleRetry(30000L);
                } catch (Exception ignored) {
                }
            }
        });
    }

    private static void scheduleRetry(long delayMs) {
        if (!RETRY_SCHEDULED.compareAndSet(false, true)) return;
        MAIN_HANDLER.postDelayed(() -> {
            RETRY_SCHEDULED.set(false);
            scheduleSync();
        }, delayMs);
    }

    private static void syncPending(long mid) {
        ArrayList<LocalPlaybackEvent> events =
                LocalPlaybackStore.getPendingEvents(mid, 20);
        for (LocalPlaybackEvent event : events) {
            if (SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0) != mid)
                return;
            try {
                if (!event.historyReported) {
                    int historyCode = HistoryApi.reportHistory(
                            event.aid, event.cid, event.positionSec);
                    if (historyCode != 0) {
                        LocalPlaybackStore.markEventFailure(
                                event.eventId, "history code=" + historyCode);
                        continue;
                    }
                    LocalPlaybackStore.markHistoryReported(event.eventId);
                }
                if (!event.clickReported) {
                    int viewCode = PlaybackReportApi.reportView(event);
                    if (viewCode != 0) {
                        LocalPlaybackStore.markEventFailure(
                                event.eventId, "view code=" + viewCode);
                        continue;
                    }
                    LocalPlaybackStore.markClickReported(event.eventId);
                }
                int heartbeatCode = PlaybackReportApi.reportHeartbeats(event);
                if (heartbeatCode != 0) {
                    LocalPlaybackStore.markEventFailure(
                            event.eventId, "heartbeat code=" + heartbeatCode);
                    continue;
                }
                LocalPlaybackStore.deleteEvent(event.eventId);
                Thread.sleep(250);
            } catch (Exception e) {
                LocalPlaybackStore.markEventFailure(event.eventId, e.toString());
            }
        }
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
                    scheduleSync();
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
