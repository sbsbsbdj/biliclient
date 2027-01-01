package com.RobinNotBad.BiliClient;

import android.annotation.SuppressLint;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;

import androidx.annotation.Nullable;
import androidx.multidex.MultiDex;

import com.RobinNotBad.BiliClient.activity.base.InstanceActivity;
import com.RobinNotBad.BiliClient.activity.user.info.UserInfoActivity;
import com.RobinNotBad.BiliClient.api.AppInfoApi;
import com.RobinNotBad.BiliClient.api.CookieRefreshApi;
import com.RobinNotBad.BiliClient.api.CookiesApi;
import com.RobinNotBad.BiliClient.api.DynamicApi;
import com.RobinNotBad.BiliClient.api.MessageApi;
import com.RobinNotBad.BiliClient.helper.sql.LocalPlaybackStore;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.OfflinePlaybackReporter;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.TerminalContext;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.Objects;

public class BiliTerminal extends Application {

    @SuppressLint("StaticFieldLeak")
    public static Context context;

    public static boolean DPI_FORCE_CHANGE = false;

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static WeakReference<InstanceActivity> instance = new WeakReference<>(null);
    private static boolean startupPosted;
    private static boolean startupStarted;

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        MultiDex.install(this);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        if (context != null) return;
        SharedPreferencesUtil.sharedPreferences = getSharedPreferences("default", MODE_PRIVATE);
        context = getFitDisplayContext(this);
        ErrorCatch errorCatch = ErrorCatch.getInstance();
        errorCatch.init(context);

        boolean debugBuild = isDebugBuild();
        Logu.LOGV_ENABLED = SharedPreferencesUtil.getBoolean("dev_logv", debugBuild);
        Logu.LOGD_ENABLED = SharedPreferencesUtil.getBoolean("dev_logd", debugBuild);
        Logu.LOGI_ENABLED = SharedPreferencesUtil.getBoolean("dev_logi", debugBuild);
    }

    public static void onFirstScreenReady() {
        if (startupPosted) return;
        startupPosted = true;
        MAIN_HANDLER.postDelayed(BiliTerminal::beginStartupAfterFirstScreen, 800L);
    }

    private static void beginStartupAfterFirstScreen() {
        if (startupStarted) return;
        startupStarted = true;
        try {
            LocalPlaybackStore.recoverInterruptedEvents(
                    () -> MAIN_HANDLER.post(BiliTerminal::afterPlaybackRecovery));
        } catch (Exception e) {
            Logu.e("离线观看", "恢复中断播放记录失败：" + e);
            MAIN_HANDLER.post(BiliTerminal::afterPlaybackRecovery);
        }
    }

    private static void afterPlaybackRecovery() {
        try {
            OfflinePlaybackReporter.startNetworkMonitor(context);
            OfflinePlaybackReporter.scheduleDelayed(3000L);
        } catch (Exception e) {
            Logu.e("离线观看", "初始化失败，播放与其他功能继续可用：" + e);
        }
        MAIN_HANDLER.postDelayed(BiliTerminal::checkDynamicUpdate, 2200L);
        MAIN_HANDLER.postDelayed(BiliTerminal::checkMessageUnread, 4200L);
        MAIN_HANDLER.postDelayed(BiliTerminal::runCookieTasks, 6500L);
        MAIN_HANDLER.postDelayed(BiliTerminal::checkAppInfo, 9000L);
    }

    private static void checkDynamicUpdate() {
        if (!isNetworkConnected()
                || !SharedPreferencesUtil.getBoolean(
                SharedPreferencesUtil.DYNAMIC_UPDATE_CHECK_ENABLE, true)
                || SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0) == 0)
            return;
        CenterThreadPool.run(() -> {
            try {
                long updateBaseline = SharedPreferencesUtil.getLong(
                        "dynamic_update_baseline", 0);
                int updateNum = DynamicApi.checkDynamicUpdate("all", updateBaseline);
                SharedPreferencesUtil.putInt(SharedPreferencesUtil.DYNAMIC_UPDATE_NUM, updateNum);
            } catch (IOException | JSONException e) {
                SharedPreferencesUtil.putInt(SharedPreferencesUtil.DYNAMIC_UPDATE_NUM, 0);
            }
        });
    }

    private static void checkMessageUnread() {
        if (!isNetworkConnected()
                || !SharedPreferencesUtil.getBoolean(
                SharedPreferencesUtil.MESSAGE_UPDATE_CHECK_ENABLE, true)
                || SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0) == 0)
            return;
        CenterThreadPool.run(() -> {
            try {
                int messageUnread = MessageApi.checkMessageUnread();
                int privateMsgUnread = MessageApi.checkPrivateMsgUnread();
                SharedPreferencesUtil.putInt(
                        SharedPreferencesUtil.MESSAGE_UPDATE_NUM,
                        messageUnread + privateMsgUnread);
            } catch (IOException | JSONException e) {
                SharedPreferencesUtil.putInt(SharedPreferencesUtil.MESSAGE_UPDATE_NUM, 0);
            }
        });
    }

    private static void runCookieTasks() {
        if (!isNetworkConnected()) return;
        CenterThreadPool.run(() -> {
            try {
                if (SharedPreferencesUtil.getLong("mid", 0) != 0)
                    checkCookieRefresh();
            } catch (Exception e) {
                Logu.w("启动", "登录信息检查失败，不影响本次启动：" + e);
            }
            try {
                CookiesApi.checkCookies();
            } catch (Exception e) {
                Logu.w("启动", "Cookie 检查失败，不影响本次启动：" + e);
            }
        });
    }

    private static void checkAppInfo() {
        if (!isNetworkConnected()) return;
        CenterThreadPool.run(() -> {
            try {
                AppInfoApi.check(context);
            } catch (Exception e) {
                Logu.w("启动", "应用信息检查失败，不影响本次启动：" + e);
            }
        });
    }

    private static void checkCookieRefresh() throws IOException {
        try {
            JSONObject cookieInfo = CookieRefreshApi.cookieInfo();
            if (cookieInfo.optBoolean("refresh")) {
                Logu.e("Cookies", "需要刷新");
                if (!Objects.equals(
                        SharedPreferencesUtil.getString(SharedPreferencesUtil.refresh_token, ""),
                        "")) {
                    String correspondPath =
                            CookieRefreshApi.getCorrespondPath(cookieInfo.getLong("timestamp"));
                    String refreshCsrf = CookieRefreshApi.getRefreshCsrf(correspondPath);
                    if (CookieRefreshApi.refreshCookie(refreshCsrf)) {
                        MsgUtil.showMsg("Cookies已刷新");
                    } else {
                        MsgUtil.showMsgLong("登录信息过期，请重新登录！");
                        resetLogin();
                    }
                }
            }
        } catch (JSONException e) {
            MsgUtil.showMsgLong("登录信息过期，请重新登录！");
            resetLogin();
        }
    }

    private static void resetLogin() {
        SharedPreferencesUtil.putLong(SharedPreferencesUtil.mid, 0L);
        SharedPreferencesUtil.putString(SharedPreferencesUtil.csrf, "");
        SharedPreferencesUtil.putString(SharedPreferencesUtil.cookies, "");
        SharedPreferencesUtil.putString(SharedPreferencesUtil.refresh_token, "");
        NetWorkUtil.refreshHeaders();
    }

    @SuppressWarnings("deprecation")
    private static boolean isNetworkConnected() {
        try {
            ConnectivityManager manager = (ConnectivityManager) context.getSystemService(
                    Context.CONNECTIVITY_SERVICE);
            if (manager == null) return false;
            NetworkInfo info = manager.getActiveNetworkInfo();
            return info != null && info.isConnected();
        } catch (Exception e) {
            return false;
        }
    }

    public static void setInstance(InstanceActivity instanceActivity) {
        instance = new WeakReference<>(instanceActivity);
    }

    @Nullable
    public static InstanceActivity getInstanceActivityOnTop() {
        return instance.get();
    }

    public static Context getFitDisplayContext(Context old) {
        float dpiTimes = SharedPreferencesUtil.getFloat("dpi", 1.0F);
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.JELLY_BEAN_MR1) return old;
        if (!DPI_FORCE_CHANGE && dpiTimes == 1.0F) return old;
        try {
            DisplayMetrics displayMetrics = old.getResources().getDisplayMetrics();
            Configuration configuration = old.getResources().getConfiguration();
            configuration.densityDpi = (int) (displayMetrics.densityDpi * dpiTimes);
            return old.createConfigurationContext(configuration);
        } catch (Exception e) {
            return old;
        }
    }

    public static int getVersion() throws PackageManager.NameNotFoundException {
        return context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionCode;
    }

    public static boolean isDebugBuild() {
        return "debug".equals(BuildConfig.BUILD_TYPE);
    }

    public static void jumpToVideo(Context context, long aid) {
        TerminalContext.getInstance().enterVideoDetailPage(context, aid);
    }

    public static void jumpToVideo(Context context, String bvid) {
        TerminalContext.getInstance().enterVideoDetailPage(context, bvid);
    }

    public static void jumpToArticle(Context context, long cvid) {
        TerminalContext.getInstance().enterArticleDetailPage(context, cvid);
    }

    public static void jumpToUser(Context context, long mid) {
        Intent intent = new Intent();
        intent.setClass(context, UserInfoActivity.class);
        intent.putExtra("mid", mid);
        context.startActivity(intent);
    }
}
