package com.RobinNotBad.BiliClient.activity;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.Bundle;
import android.util.Log;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.settings.setup.SetupUIActivity;
import com.RobinNotBad.BiliClient.activity.video.RecommendActivity;
import com.RobinNotBad.BiliClient.activity.video.local.LocalListActivity;
import com.RobinNotBad.BiliClient.api.AppInfoApi;
import com.RobinNotBad.BiliClient.api.CookieRefreshApi;
import com.RobinNotBad.BiliClient.api.CookiesApi;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.Objects;
import java.util.Timer;
import java.util.TimerTask;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

//启动页面
//一切的一切的开始

@SuppressLint("CustomSplashScreen")
public class SplashActivity extends Activity {
    private static final String STARTUP_PROBE_URL =
            "https://api.bilibili.com/x/web-interface/nav";
    private static final long STARTUP_PROBE_TIMEOUT_MS = 1000L;

    private TextView splashTextView;
    private int splashFrame;
    private Timer splashTimer;
    private String splashText = "欢迎使用\n哔哩终端";

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(BiliTerminal.getFitDisplayContext(newBase));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setTheme(R.style.Theme_BiliClient);
        setContentView(R.layout.activity_splash);
        Log.e("debug", "进入应用");

        splashTextView = findViewById(R.id.splashText);
        splashText = SharedPreferencesUtil.getString("ui_splashtext", "欢迎使用\n哔哩终端");

        splashTimer = new Timer();
        splashTimer.schedule(new TimerTask() {
            @Override
            public void run() {
                runOnUiThread(() -> showSplashText(splashFrame));
                splashFrame++;
                if (splashFrame > splashText.length()) this.cancel();
            }
        }, 100, 100);

        if (!SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.setup, false)) {
            startActivity(new Intent(this, SetupUIActivity.class));
            interruptSplash();
            finish();
            return;
        }

        CenterThreadPool.run(() -> {
            boolean online = canUseBiliClient();
            runOnUiThread(() -> startMainPage(online));
        });
    }

    private void startMainPage(boolean online) {
        if (isFinishing()) return;
        Intent intent;
        if (online) {
            intent = new Intent(this, RecommendActivity.class);
            intent.putExtra("fallback_to_cache", true);
            CenterThreadPool.run(this::runBackgroundStartupTasks);
            CenterThreadPool.run(() -> AppInfoApi.check(SplashActivity.this));
        } else {
            intent = new Intent(this, LocalListActivity.class);
        }
        interruptSplash();
        startActivity(intent);
        finish();
    }

    private boolean canUseBiliClient() {
        if (!isNetworkConnected()) return false;
        OkHttpClient.Builder builder = NetWorkUtil.setOkHttpSsl(
                new OkHttpClient.Builder());
        OkHttpClient client = builder
                .dns(new NetWorkUtil.Inet4Selector())
                .followRedirects(false)
                .connectTimeout(STARTUP_PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .readTimeout(STARTUP_PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .writeTimeout(STARTUP_PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .callTimeout(STARTUP_PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .retryOnConnectionFailure(false)
                .build();
        Request request = new Request.Builder()
                .url(STARTUP_PROBE_URL)
                .get()
                .build();
        try (Response response = client.newCall(request).execute()) {
            return response.code() < 500;
        } catch (IOException | RuntimeException ignored) {
            return false;
        }
    }

    @SuppressWarnings("deprecation")
    private boolean isNetworkConnected() {
        ConnectivityManager manager =
                (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        if (manager == null) return false;
        NetworkInfo info = manager.getActiveNetworkInfo();
        return info != null && info.isConnected();
    }

    private void runBackgroundStartupTasks() {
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
    }

    private void checkCookieRefresh() throws IOException {
        try {
            JSONObject cookieInfo = CookieRefreshApi.cookieInfo();
            if (cookieInfo.optBoolean("refresh")) {
                Log.e("Cookies", "需要刷新");
                if (!Objects.equals(SharedPreferencesUtil.getString(SharedPreferencesUtil.refresh_token, ""), "")) {
                    String correspondPath = CookieRefreshApi.getCorrespondPath(cookieInfo.getLong("timestamp"));
                    Log.e("CorrespondPath", correspondPath);
                    String refreshCsrf = CookieRefreshApi.getRefreshCsrf(correspondPath);
                    Log.e("RefreshCsrf", refreshCsrf);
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

    private void resetLogin() {
        SharedPreferencesUtil.putLong(SharedPreferencesUtil.mid, 0L);
        SharedPreferencesUtil.putString(SharedPreferencesUtil.csrf, "");
        SharedPreferencesUtil.putString(SharedPreferencesUtil.cookies, "");
        SharedPreferencesUtil.putString(SharedPreferencesUtil.refresh_token, "");
        NetWorkUtil.refreshHeaders();
    }

    @SuppressLint("SetTextI18n")
    private void showSplashText(int i) {
        if (i > splashText.length()) splashTextView.setText(splashText);
        else splashTextView.setText(splashText.substring(0, i) + "_");
    }

    private void interruptSplash() {
        if (splashTimer != null) splashTimer.cancel();
        splashTimer = null;
        runOnUiThread(() -> splashTextView.setText(splashText));
    }
}
