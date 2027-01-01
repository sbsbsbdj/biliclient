package com.RobinNotBad.BiliClient.service;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;

import androidx.core.app.NotificationCompat;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.player.PlayerActivity;
import com.RobinNotBad.BiliClient.api.HistoryApi;
import com.RobinNotBad.BiliClient.helper.sql.LocalPlaybackStore;
import com.RobinNotBad.BiliClient.model.LocalEpisode;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.LocalPlaybackTracker;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.StringUtil;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

import tv.danmaku.ijk.media.player.IMediaPlayer;
import tv.danmaku.ijk.media.player.IjkMediaPlayer;

/**
 * 后台音频播放服务。只保留声音，退出播放器界面后仍由前台服务继续播放。
 * 所有系统能力均兼容 API 14（Android 4.0）。
 */
public class BackgroundAudioService extends Service implements IjkMediaPlayer.OnPreparedListener {
    public static final String ACTION_PLAY = "com.RobinNotBad.BiliClient.action.BACKGROUND_AUDIO_PLAY";
    public static final String ACTION_TOGGLE = "com.RobinNotBad.BiliClient.action.BACKGROUND_AUDIO_TOGGLE";
    public static final String ACTION_STOP = "com.RobinNotBad.BiliClient.action.BACKGROUND_AUDIO_STOP";

    private static final String CHANNEL_ID = "biliterminal_background_audio";
    private static final int NOTIFICATION_ID = 1031;
    private static final long TICK_INTERVAL_MS = 1000L;
    private static final long NOTIFICATION_UPDATE_INTERVAL_MS = 5000L;
    private static final long WAKE_LOCK_TIMEOUT_MS = 30L * 60L * 1000L;
    private static final long WAKE_LOCK_RENEW_MS = 25L * 60L * 1000L;

    private static volatile BackgroundAudioService instance;
    private static volatile boolean active;
    private static volatile boolean playing;
    private static volatile long positionSnapshot;
    private static volatile long durationSnapshot;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Runnable tickRunnable = new Runnable() {
        @Override
        public void run() {
            if (!active) return;
            if (playing && prepared && player != null) {
                long pos = currentPosition();
                long dur = currentDuration();
                positionSnapshot = pos;
                durationSnapshot = dur;
                if (localPlaybackTracker != null) {
                    localPlaybackTracker.onPlaybackTick(pos, dur);
                }
                acquireWakeLock();
                long now = android.os.SystemClock.elapsedRealtime();
                if (now - lastNotificationUpdate >= NOTIFICATION_UPDATE_INTERVAL_MS) {
                    lastNotificationUpdate = now;
                    updateNotification();
                }
            }
            if (active) {
                mainHandler.postDelayed(this, TICK_INTERVAL_MS);
            }
        }
    };

    private IjkMediaPlayer player;
    private boolean prepared;
    private boolean destroyed;
    private LocalPlaybackTracker localPlaybackTracker;
    private AudioManager audioManager;
    private MediaSession mediaSession;
    private PowerManager.WakeLock wakeLock;
    private boolean audioFocusRequested;
    private boolean pausedByAudioFocusLoss;
    private int foregroundPlayerCount;
    private boolean resumeAfterForeground;
    private long lastNotificationUpdate;
    private long wakeLockRenewAt;
    private WindowManager windowManager;
    private View floatingButton;
    private WindowManager.LayoutParams floatingButtonParams;
    private int floatingDragTouchSlop;

    private Intent playbackIntent;
    private String sourceUrl = "";
    private String title = "";
    private boolean localSource;
    private long aid;
    private long cid;
    private long mid;
    private String localPlaybackKey = "";
    private String localCacheKey = "";
    private String localEpisodeKey = "";
    private long startPositionMs;
    private int sessionId;

    private static final AudioManager.OnAudioFocusChangeListener AUDIO_FOCUS_LISTENER =
            new AudioManager.OnAudioFocusChangeListener() {
                @Override
                public void onAudioFocusChange(int focusChange) {
                    BackgroundAudioService service = instance;
                    if (service == null || !service.active) return;
                    service.mainHandler.post(() -> service.handleAudioFocusChange(focusChange));
                }
            };

    public static boolean isActive() {
        return instance != null && active;
    }

    public static boolean isPlaying() {
        return instance != null && active && playing;
    }

    public static void startPlayback(Context context, Intent intent) {
        Intent serviceIntent = new Intent(intent);
        serviceIntent.setClass(context, BackgroundAudioService.class);
        serviceIntent.setAction(ACTION_PLAY);
        serviceIntent.setFlags(0);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(serviceIntent);
        } else {
            context.startService(serviceIntent);
        }
    }

    /**
     * 从通知回到播放器前，把服务当前进度交给播放器并立即停止服务，避免两套播放器同时出声。
     */
    public static long takeOverPosition(int expectedSessionId) {
        BackgroundAudioService service = instance;
        if (service == null || !service.active) return -1;
        boolean sameSession = expectedSessionId <= 0 || expectedSessionId == service.sessionId;
        long position = service.currentPosition();
        service.stopPlaybackAndSelf(false);
        return sameSession ? position : -1;
    }

    /**
     * 用户打开前台视频时，先暂停正在后台播放的声音，但保留服务和悬浮窗。
     */
    public static void pauseForForeground() {
        BackgroundAudioService service = instance;
        if (service == null || !service.active) return;
        service.mainHandler.post(service::pauseForForegroundInternal);
    }

    /**
     * 前台视频关闭后，如果原先的后台播放正在播放，则自动继续。
     */
    public static void resumeAfterForeground() {
        BackgroundAudioService service = instance;
        if (service == null || !service.active) return;
        service.mainHandler.post(service::resumeAfterForegroundInternal);
    }

    /**
     * 用户在前台选择另一个视频时，停止旧的后台播放，避免声音重叠。
     */
    public static void stopActive(Context context) {
        BackgroundAudioService service = instance;
        if (service != null && service.active) {
            service.stopPlaybackAndSelf(true);
        } else if (context != null) {
            context.stopService(new Intent(context, BackgroundAudioService.class));
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        windowManager = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        floatingDragTouchSlop = ViewConfiguration.get(this).getTouchSlop();
        PowerManager powerManager = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (powerManager != null) {
            wakeLock = powerManager.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK, "BiliTerminal:BackgroundAudio");
            wakeLock.setReferenceCounted(false);
        }
        createNotificationChannel();
        initMediaSession();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_PLAY.equals(action)) {
            prepareMetadata(intent);
            startForeground(NOTIFICATION_ID, buildNotification("正在准备后台播放", currentPosition()));
            showFloatingButton();
            beginPlayback(intent);
            return START_NOT_STICKY;
        }
        if (ACTION_TOGGLE.equals(action)) {
            if (active) {
                showFloatingButton();
                if (playing) {
                    pausePlayback(true);
                } else if (foregroundPlayerCount > 0) {
                    // 前台正在看视频时不允许从通知恢复后台声音，避免两路声音重叠。
                    updateMediaSession();
                    updateNotification();
                    MsgUtil.showMsg("正在前台观看视频，关闭后会自动继续");
                } else {
                    resumePlayback();
                }
            } else {
                stopSelf();
            }
            return START_NOT_STICKY;
        }
        if (ACTION_STOP.equals(action)) {
            stopPlaybackAndSelf(true);
            return START_NOT_STICKY;
        }
        if (!active) {
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    private void prepareMetadata(Intent intent) {
        playbackIntent = new Intent(intent);
        playbackIntent.setClass(this, BackgroundAudioService.class);
        playbackIntent.setAction(null);
        playbackIntent.removeExtra("from_background_service");
        playbackIntent.removeExtra("session_id");

        sourceUrl = safe(intent.getStringExtra("url"));
        title = safe(intent.getStringExtra("title"));
        localSource = !sourceUrl.startsWith("http");
        aid = intent.getLongExtra("aid", 0);
        cid = intent.getLongExtra("cid", 0);
        mid = intent.getLongExtra("mid", 0);
        localPlaybackKey = safe(intent.getStringExtra("local_playback_key"));
        localCacheKey = safe(intent.getStringExtra("local_cache_key"));
        localEpisodeKey = safe(intent.getStringExtra("local_episode_key"));
        startPositionMs = Math.max(0L, intent.getIntExtra("progress", 0));
        durationSnapshot = Math.max(0L, intent.getIntExtra("background_duration", 0));
        positionSnapshot = startPositionMs;
        sessionId = (int) (System.currentTimeMillis() & 0x7fffffffL);
    }

    private void beginPlayback(Intent intent) {
        foregroundPlayerCount = 0;
        resumeAfterForeground = false;
        if (localPlaybackTracker != null) {
            localPlaybackTracker.finish(currentPosition(), currentDuration());
            localPlaybackTracker = null;
        }
        releasePlayer();
        if (sourceUrl.isEmpty()) {
            MsgUtil.showMsg("后台播放失败：视频地址为空");
            stopPlaybackAndSelf(false);
            return;
        }

        if (localSource && !localPlaybackKey.isEmpty()) {
            try {
                LocalEpisode episode = new LocalEpisode();
                episode.aid = aid;
                episode.cid = cid;
                episode.episodeKey = localEpisodeKey;
                episode.title = title;
                long currentMid = SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0);
                localPlaybackTracker = new LocalPlaybackTracker(
                        localPlaybackKey, localCacheKey, episode, currentMid);
            } catch (Exception e) {
                Logu.w("后台播放", "本地进度初始化失败，继续普通音频播放：" + e);
                localPlaybackTracker = null;
            }
        }

        try {
            IjkMediaPlayer.loadLibrariesOnce(null);
            player = new IjkMediaPlayer();
            preparePlayerOptions(player);
            if (!localSource) {
                Map<String, String> headers = new HashMap<>();
                headers.put("Referer", "https://www.bilibili.com/");
                headers.put("Cookie", SharedPreferencesUtil.getString(
                        SharedPreferencesUtil.cookies, ""));
                player.setDataSource(sourceUrl, headers);
            } else {
                player.setDataSource(sourceUrl);
            }

            player.setOnPreparedListener(this);
            player.setOnCompletionListener(mediaPlayer -> mainHandler.post(this::onPlaybackCompleted));
            player.setOnErrorListener((mediaPlayer, what, extra) -> {
                mainHandler.post(() -> onPlaybackError(what, extra));
                return true;
            });
            prepared = false;
            playing = false;
            active = true;
            pausedByAudioFocusLoss = false;
            setMediaSessionActivity(startPositionMs);
            player.prepareAsync();
            Logu.v("后台播放", "开始准备：" + title + " / " + sourceUrl);
        } catch (Exception e) {
            Logu.e("后台播放", "创建播放器失败：" + e);
            MsgUtil.showMsg("后台播放失败");
            stopPlaybackAndSelf(false);
        }
    }

    private void preparePlayerOptions(IjkMediaPlayer mediaPlayer) {
        mediaPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "vn", 1);
        mediaPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_CODEC, "skip_frame", 48);
        mediaPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_CODEC, "skip_loop_filter", 48);
        mediaPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "opensles",
                SharedPreferencesUtil.getBoolean("player_audio", false) ? 1 : 0);
        mediaPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "start-on-prepared", 0);
        mediaPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "soundtouch", 1);
        mediaPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "analyzeduration", 100);
        mediaPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "dns_cache_clear", 1);
        mediaPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "fflags", "flush_packets");
        mediaPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "reconnect", 1);
        if (!localSource) {
            mediaPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "packet-buffering", 1);
            mediaPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER,
                    "max-buffer-size", 15 * 1024 * 1024);
            mediaPlayer.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT,
                    "user_agent", com.RobinNotBad.BiliClient.util.NetWorkUtil.USER_AGENT_WEB);
        }
    }

    @Override
    public void onPrepared(IMediaPlayer mediaPlayer) {
        if (destroyed || !active || player == null) return;
        prepared = true;
        durationSnapshot = Math.max(0L, player.getDuration());
        startPositionMs = normalizeStartPosition(startPositionMs, durationSnapshot);
        if (startPositionMs > 0) {
            player.seekTo(startPositionMs);
        }
        if (localPlaybackTracker != null) {
            localPlaybackTracker.onSeek(startPositionMs);
        }
        if (foregroundPlayerCount > 0) {
            playing = false;
            updateMediaSession();
            updateNotification();
            return;
        }
        requestAudioFocus();
        player.start();
        playing = true;
        acquireWakeLock();
        showFloatingButton();
        lastNotificationUpdate = android.os.SystemClock.elapsedRealtime();
        updateMediaSession();
        updateNotification();
        mainHandler.removeCallbacks(tickRunnable);
        mainHandler.postDelayed(tickRunnable, TICK_INTERVAL_MS);
    }

    private static long normalizeStartPosition(long positionMs, long durationMs) {
        if (positionMs <= 0) return 0;
        if (durationMs > 1000 && positionMs >= durationMs - 1000) return 0;
        return positionMs;
    }

    private void pauseForForegroundInternal() {
        if (!active) return;
        foregroundPlayerCount++;
        if (foregroundPlayerCount > 1) return;
        if (playing || !prepared || pausedByAudioFocusLoss) {
            resumeAfterForeground = true;
            if (playing) {
                pausePlayback(true);
            } else {
                updateMediaSession();
                updateNotification();
            }
        } else {
            resumeAfterForeground = false;
            updateMediaSession();
            updateNotification();
        }
        showFloatingButton();
    }

    private void resumeAfterForegroundInternal() {
        if (!active) {
            foregroundPlayerCount = 0;
            resumeAfterForeground = false;
            return;
        }
        if (foregroundPlayerCount > 0) foregroundPlayerCount--;
        if (foregroundPlayerCount > 0) return;
        boolean shouldResume = resumeAfterForeground;
        resumeAfterForeground = false;
        if (shouldResume && !playing) {
            if (prepared) {
                resumePlayback();
                return;
            }
        }
        updateMediaSession();
        updateNotification();
    }

    private void pausePlayback(boolean abandonFocus) {
        if (!active) return;
        long position = currentPosition();
        long duration = currentDuration();
        positionSnapshot = position;
        durationSnapshot = duration;
        if (prepared && player != null && playing) {
            try {
                player.pause();
            } catch (Exception e) {
                Logu.w("后台播放", "暂停失败：" + e);
            }
        }
        playing = false;
        pausedByAudioFocusLoss = false;
        mainHandler.removeCallbacks(tickRunnable);
        releaseWakeLock();
        if (localPlaybackTracker != null) {
            localPlaybackTracker.onPause(position, duration);
        }
        if (abandonFocus) {
            abandonAudioFocus();
        }
        updateMediaSession();
        updateNotification();
    }

    private void resumePlayback() {
        if (!active || player == null) return;
        if (!prepared) return;
        requestAudioFocus();
        try {
            player.start();
        } catch (Exception e) {
            Logu.w("后台播放", "继续播放失败：" + e);
            MsgUtil.showMsg("后台播放继续失败");
            return;
        }
        playing = true;
        pausedByAudioFocusLoss = false;
        acquireWakeLock();
        showFloatingButton();
        lastNotificationUpdate = android.os.SystemClock.elapsedRealtime();
        updateMediaSession();
        updateNotification();
        mainHandler.removeCallbacks(tickRunnable);
        mainHandler.postDelayed(tickRunnable, TICK_INTERVAL_MS);
    }

    private void handleAudioFocusChange(int focusChange) {
        if (!active) return;
        if (focusChange == AudioManager.AUDIOFOCUS_LOSS
                || focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                || focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
            if (playing) {
                pausedByAudioFocusLoss = true;
                pausePlayback(false);
            }
        } else if (focusChange == AudioManager.AUDIOFOCUS_GAIN && pausedByAudioFocusLoss
                && foregroundPlayerCount == 0) {
            resumePlayback();
        }
    }

    private void onPlaybackCompleted() {
        if (!active) return;
        long duration = currentDuration();
        if (localPlaybackTracker != null) {
            localPlaybackTracker.onCompletion(duration);
            localPlaybackTracker = null;
        }
        reportOnlineHistory(0, true);
        stopForeground(true);
        releasePlaybackResources();
        cleanupServiceState();
        stopSelf();
    }

    private void onPlaybackError(int what, int extra) {
        if (destroyed) return;
        Logu.e("后台播放", "播放错误：" + what + " / " + extra);
        MsgUtil.showMsg("后台播放中断，请回到播放器重试");
        stopPlaybackAndSelf(true);
    }

    private void stopPlaybackAndSelf(boolean reportProgress) {
        if (destroyed) return;
        long position = currentPosition();
        long duration = currentDuration();
        if (localPlaybackTracker != null) {
            localPlaybackTracker.finish(position, duration);
            localPlaybackTracker = null;
        }
        if (reportProgress) {
            reportOnlineHistory(position, duration > 0 && position >= duration - 1500);
        }
        stopForeground(true);
        releasePlaybackResources();
        cleanupServiceState();
        stopSelf();
    }

    private void cleanupServiceState() {
        active = false;
        playing = false;
        prepared = false;
        pausedByAudioFocusLoss = false;
        foregroundPlayerCount = 0;
        resumeAfterForeground = false;
        positionSnapshot = 0;
        durationSnapshot = 0;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP && mediaSession != null) {
            try {
                mediaSession.setActive(false);
            } catch (Exception ignored) {
            }
        }
        abandonAudioFocus();
        releaseWakeLock();
    }

    private void releasePlaybackResources() {
        mainHandler.removeCallbacks(tickRunnable);
        removeFloatingButton();
        releasePlayer();
    }

    private void releasePlayer() {
        final IjkMediaPlayer oldPlayer = player;
        player = null;
        prepared = false;
        if (oldPlayer == null) return;
        try {
            oldPlayer.setOnPreparedListener(null);
            oldPlayer.setOnCompletionListener(null);
            oldPlayer.setOnErrorListener(null);
            oldPlayer.setOnInfoListener(null);
            oldPlayer.setOnBufferingUpdateListener(null);
        } catch (Exception ignored) {
        }
        // IjkPlayer 的 reset/release 会等待解码线程退出，放到后台避免卡住主线程。
        CenterThreadPool.run(() -> {
            try {
                oldPlayer.reset();
            } catch (Exception ignored) {
            }
            try {
                oldPlayer.release();
            } catch (Exception ignored) {
            }
        });
    }

    @SuppressLint("NewApi")
    private boolean canDrawOverlay() {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.M
                || Settings.canDrawOverlays(this);
    }

    @SuppressLint("NewApi")
    private int floatingWindowType() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            return WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
        }
        return WindowManager.LayoutParams.TYPE_PHONE;
    }

    private int dp(float value) {
        return Math.max(1, Math.round(value * getResources().getDisplayMetrics().density));
    }

    @SuppressLint("ClickableViewAccessibility")
    private void showFloatingButton() {
        if (destroyed || floatingButton != null || windowManager == null || !canDrawOverlay()) {
            return;
        }
        try {
            int size = dp(36f);
            int padding = dp(6f);
            FrameLayout container = new FrameLayout(this);
            GradientDrawable background = new GradientDrawable();
            background.setShape(GradientDrawable.OVAL);
            background.setColor(0xE6222222);
            background.setStroke(dp(1.5f), 0xFF4A90E2);
            container.setBackgroundDrawable(background);
            container.setPadding(padding, padding, padding, padding);
            container.setContentDescription("返回视频主界面");
            container.setOnClickListener(view -> returnToMainPlayerFromOverlay());
            ImageView icon = new ImageView(this);
            icon.setImageResource(R.mipmap.icon_background_audio);
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            container.addView(icon, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));

            WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                    size, size, floatingWindowType(),
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                    PixelFormat.TRANSLUCENT);
            params.gravity = Gravity.TOP | Gravity.START;
            DisplayMetrics metrics = getResources().getDisplayMetrics();
            params.x = dp(2f);
            params.y = Math.max(dp(52f), (metrics.heightPixels - size) / 2);
            container.setOnTouchListener(new FloatingButtonTouchListener(params));
            windowManager.addView(container, params);
            floatingButton = container;
            floatingButtonParams = params;
            Logu.v("后台播放", "悬浮返回按钮已显示");
        } catch (Exception e) {
            floatingButton = null;
            floatingButtonParams = null;
            Logu.w("后台播放", "悬浮按钮显示失败，不影响声音播放：" + e);
        }
    }

    private void removeFloatingButton() {
        View button = floatingButton;
        floatingButton = null;
        floatingButtonParams = null;
        if (button == null || windowManager == null) return;
        try {
            windowManager.removeView(button);
        } catch (Exception ignored) {
        }
    }

    private void returnToMainPlayerFromOverlay() {
        PlayerActivity.finishActiveForegroundForBackgroundSwitch();
        long position = currentPosition();
        Intent openIntent = buildOpenPlayerIntent(position);
        stopPlaybackAndSelf(true);
        try {
            startActivity(openIntent);
        } catch (Exception e) {
            Logu.e("后台播放", "悬浮窗返回播放器失败：" + e);
            MsgUtil.showMsg("返回播放器失败，请点击通知");
        }
    }

    private final class FloatingButtonTouchListener implements View.OnTouchListener {
        private final WindowManager.LayoutParams params;
        private float downRawX;
        private float downRawY;
        private int downX;
        private int downY;
        private boolean moved;

        FloatingButtonTouchListener(WindowManager.LayoutParams params) {
            this.params = params;
        }

        @Override
        public boolean onTouch(View view, MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downRawX = event.getRawX();
                    downRawY = event.getRawY();
                    downX = params.x;
                    downY = params.y;
                    moved = false;
                    view.setAlpha(0.72f);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float dx = event.getRawX() - downRawX;
                    float dy = event.getRawY() - downRawY;
                    if (!moved && dx * dx + dy * dy > floatingDragTouchSlop * floatingDragTouchSlop) {
                        moved = true;
                    }
                    if (moved && windowManager != null && floatingButton != null) {
                        DisplayMetrics metrics = getResources().getDisplayMetrics();
                        int maxX = Math.max(0, metrics.widthPixels - params.width);
                        int maxY = Math.max(0, metrics.heightPixels - params.height);
                        params.x = Math.max(0, Math.min(maxX, downX + Math.round(dx)));
                        params.y = Math.max(0, Math.min(maxY, downY + Math.round(dy)));
                        try {
                            windowManager.updateViewLayout(floatingButton, params);
                        } catch (Exception ignored) {
                        }
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    view.setAlpha(1f);
                    if (!moved) {
                        view.performClick();
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    view.setAlpha(1f);
                    return true;
                default:
                    return false;
            }
        }
    }

    private long currentPosition() {
        IjkMediaPlayer current = player;
        if (current != null && prepared) {
            try {
                return Math.max(0L, current.getCurrentPosition());
            } catch (Exception ignored) {
            }
        }
        return Math.max(0L, positionSnapshot);
    }

    private long currentDuration() {
        IjkMediaPlayer current = player;
        if (current != null && prepared) {
            try {
                long duration = current.getDuration();
                if (duration > 0) return duration;
            } catch (Exception ignored) {
            }
        }
        return Math.max(0L, durationSnapshot);
    }

    @SuppressWarnings("deprecation")
    private void requestAudioFocus() {
        if (audioManager == null || audioFocusRequested) return;
        try {
            int result = audioManager.requestAudioFocus(
                    AUDIO_FOCUS_LISTENER, AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN);
            audioFocusRequested = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        } catch (Exception e) {
            audioFocusRequested = false;
        }
    }

    @SuppressWarnings("deprecation")
    private void abandonAudioFocus() {
        if (audioManager == null || !audioFocusRequested) return;
        audioFocusRequested = false;
        try {
            audioManager.abandonAudioFocus(AUDIO_FOCUS_LISTENER);
        } catch (Exception ignored) {
        }
    }

    private void acquireWakeLock() {
        if (wakeLock == null) return;
        long now = android.os.SystemClock.elapsedRealtime();
        if (wakeLock.isHeld() && now < wakeLockRenewAt) return;
        try {
            if (wakeLock.isHeld()) wakeLock.release();
            wakeLock.acquire(WAKE_LOCK_TIMEOUT_MS);
            wakeLockRenewAt = now + WAKE_LOCK_RENEW_MS;
        } catch (Exception e) {
            Logu.w("后台播放", "获取唤醒锁失败：" + e);
        }
    }

    private void releaseWakeLock() {
        wakeLockRenewAt = 0;
        if (wakeLock != null && wakeLock.isHeld()) {
            try {
                wakeLock.release();
            } catch (Exception ignored) {
            }
        }
    }

    private void reportOnlineHistory(long positionMs, boolean completed) {
        if (localSource || mid == 0 || aid == 0 || cid == 0) return;
        final long progress = completed ? -1L : Math.max(0L, positionMs / 1000L);
        final long reportAid = aid;
        final long reportCid = cid;
        CenterThreadPool.run(() -> {
            try {
                HistoryApi.reportHistory(reportAid, reportCid, progress);
            } catch (IOException | org.json.JSONException e) {
                Logu.w("后台播放", "历史进度上报失败：" + e);
            } catch (Exception e) {
                Logu.w("后台播放", "历史进度上报失败：" + e);
            }
        });
    }

    @SuppressLint("NewApi")
    @SuppressWarnings("WrongConstant")
    private void initMediaSession() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return;
        mediaSession = new MediaSession(this, "BiliTerminalBackgroundAudio");
        mediaSession.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS
                | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        mediaSession.setCallback(new MediaSession.Callback() {
            @Override
            public void onPlay() {
                super.onPlay();
                mainHandler.post(() -> {
                    if (active && !playing && foregroundPlayerCount == 0) resumePlayback();
                });
            }

            @Override
            public void onPause() {
                super.onPause();
                mainHandler.post(() -> {
                    if (active && playing) pausePlayback(true);
                });
            }

            @Override
            public void onStop() {
                super.onStop();
                mainHandler.post(() -> {
                    if (active) stopPlaybackAndSelf(true);
                });
            }

            @Override
            public void onSeekTo(long pos) {
                super.onSeekTo(pos);
                mainHandler.post(() -> seekBackgroundPlayback(pos));
            }
        });
        mediaSession.setActive(true);
    }

    @SuppressLint("NewApi")
    private void updateMediaSession() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP || mediaSession == null) return;
        String safeTitle = title.isEmpty() ? "后台音频" : title;
        long duration = currentDuration();
        long position = currentPosition();
        MediaMetadata.Builder metadata = new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, safeTitle);
        if (duration > 0) {
            metadata.putLong(MediaMetadata.METADATA_KEY_DURATION, duration);
        }
        mediaSession.setMetadata(metadata.build());

        int state = playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED;
        long actions = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_STOP
                | PlaybackState.ACTION_SEEK_TO;
        PlaybackState.Builder playbackState = new PlaybackState.Builder()
                .setActions(actions)
                .setState(state, position, playing ? 1f : 0f)
                .setBufferedPosition(Math.max(position, duration));
        mediaSession.setPlaybackState(playbackState.build());
        setMediaSessionActivity(position);
    }

    @SuppressLint("NewApi")
    private void setMediaSessionActivity(long positionMs) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP && mediaSession != null) {
            mediaSession.setSessionActivity(buildOpenPlayerPendingIntent(positionMs));
        }
    }

    private void seekBackgroundPlayback(long positionMs) {
        if (!active || player == null || !prepared) return;
        long duration = currentDuration();
        long target = Math.max(0L, duration > 0 ? Math.min(positionMs, duration) : positionMs);
        try {
            player.seekTo(target);
            positionSnapshot = target;
            if (localPlaybackTracker != null) {
                localPlaybackTracker.onSeek(target);
            }
            updateMediaSession();
            updateNotification();
        } catch (Exception e) {
            Logu.w("后台播放", "后台拖动失败：" + e);
        }
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager == null) return;
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "后台播放", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("在后台继续播放视频声音");
        channel.setSound(null, null);
        channel.enableVibration(false);
        channel.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        manager.createNotificationChannel(channel);
    }

    private void updateNotification() {
        if (!active || destroyed) return;
        String state;
        if (playing) {
            state = "正在后台播放";
        } else if (foregroundPlayerCount > 0 && resumeAfterForeground) {
            state = "前台看视频时已暂停";
        } else {
            state = "后台播放已暂停";
        }
        Notification notification = buildNotification(state, currentPosition());
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager != null) manager.notify(NOTIFICATION_ID, notification);
    }

    @SuppressLint("UnspecifiedImmutableFlag")
    private Notification buildNotification(String state, long positionMs) {
        String safeTitle = title.isEmpty() ? "后台音频" : title;
        String time = StringUtil.toTime((int) Math.max(0L, positionMs / 1000L));
        String text = state + " · " + time;

        PendingIntent contentIntent = buildOpenPlayerPendingIntent(positionMs);

        int toggleIcon = playing
                ? android.R.drawable.ic_media_pause
                : android.R.drawable.ic_media_play;
        String toggleLabel = playing ? "暂停" : "继续";
        PendingIntent toggleIntent = servicePendingIntent(ACTION_TOGGLE, 1);
        PendingIntent stopIntent = servicePendingIntent(ACTION_STOP, 2);

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.mipmap.icon)
                .setContentTitle(safeTitle)
                .setContentText(text)
                .setContentIntent(contentIntent)
                .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setSound(null)
                .setVibrate(null)
                .addAction(toggleIcon, toggleLabel, toggleIntent)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "停止", stopIntent)
                .build();
    }

    private Intent buildOpenPlayerIntent(long positionMs) {
        Intent openIntent = new Intent(this, PlayerActivity.class);
        if (playbackIntent != null) {
            openIntent.putExtras(playbackIntent);
        }
        openIntent.setAction(null);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        openIntent.putExtra("from_background_service", true);
        openIntent.putExtra("session_id", sessionId);
        openIntent.putExtra("progress", (int) positionMs);
        if (!openIntent.hasExtra("danmaku")) {
            openIntent.putExtra("danmaku", "");
        }
        return openIntent;
    }

    @SuppressLint("UnspecifiedImmutableFlag")
    private PendingIntent buildOpenPlayerPendingIntent(long positionMs) {
        return PendingIntent.getActivity(
                this, NOTIFICATION_ID, buildOpenPlayerIntent(positionMs),
                PendingIntent.FLAG_UPDATE_CURRENT);
    }

    @SuppressLint("UnspecifiedImmutableFlag")
    private PendingIntent servicePendingIntent(String action, int requestCode) {
        Intent intent = new Intent(this, BackgroundAudioService.class);
        intent.setAction(action);
        return PendingIntent.getService(
                this, requestCode, intent, PendingIntent.FLAG_UPDATE_CURRENT);
    }

    @Override
    public void onDestroy() {
        destroyed = true;
        mainHandler.removeCallbacksAndMessages(null);
        long position = currentPosition();
        long duration = currentDuration();
        if (localPlaybackTracker != null) {
            localPlaybackTracker.finish(position, duration);
            localPlaybackTracker = null;
        }
        releasePlaybackResources();
        abandonAudioFocus();
        releaseWakeLock();
        active = false;
        playing = false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP && mediaSession != null) {
            try {
                mediaSession.release();
            } catch (Exception ignored) {
            }
            mediaSession = null;
        }
        if (instance == this) instance = null;
        super.onDestroy();
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }
}