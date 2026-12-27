package com.RobinNotBad.BiliClient.activity.video.local;

import android.annotation.SuppressLint;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.Bundle;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.adapter.video.LegacyCacheRepairAdapter;
import com.RobinNotBad.BiliClient.ui.widget.recycler.CustomLinearManager;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.LegacyCacheRepairEngine;
import com.RobinNotBad.BiliClient.util.MsgUtil;

import java.util.ArrayList;

public class LegacyCacheRepairActivity extends BaseActivity {
    private LegacyCacheRepairAdapter adapter;
    private ArrayList<LegacyCacheRepairEngine.CacheGroup> groups =
            new ArrayList<>();
    private volatile boolean running;

    @SuppressLint("MissingInflatedId")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_simple_list);
        ((TextView) findViewById(R.id.pageName)).setText("补全旧缓存信息");
        findViewById(R.id.top).setOnClickListener(view -> finish());

        RecyclerView recyclerView = findViewById(R.id.recyclerView);
        recyclerView.setLayoutManager(new CustomLinearManager(this));
        adapter = new LegacyCacheRepairAdapter(this);
        adapter.setOnActionListener(this::startAutoRepair);
        adapter.setOnItemListener(this::openManualSelection);
        recyclerView.setAdapter(adapter);
        loadGroups();
    }

    private void loadGroups() {
        CenterThreadPool.run(() -> {
            ArrayList<LegacyCacheRepairEngine.CacheGroup> loaded =
                    LegacyCacheRepairEngine.scan();
            runOnUiThread(() -> {
                groups = loaded;
                refreshList();
                if (loaded.isEmpty())
                    MsgUtil.showMsg("所有缓存都已包含完整信息");
            });
        });
    }

    private void refreshList() {
        adapter.submit(new ArrayList<>(groups), running);
    }

    private void startAutoRepair() {
        if (running) return;
        if (!isNetworkConnected()) {
            MsgUtil.showMsg("请先连接网络");
            return;
        }
        running = true;
        refreshList();
        CenterThreadPool.run(() -> {
            try {
                for (LegacyCacheRepairEngine.CacheGroup group
                        : new ArrayList<>(groups)) {
                    if (!running) break;
                    if (!LegacyCacheRepairEngine.STATE_PENDING.equals(group.state)
                            && !LegacyCacheRepairEngine.STATE_ERROR.equals(
                            group.state))
                        continue;
                    group.state = LegacyCacheRepairEngine.STATE_SEARCHING;
                    group.message = "正在匹配";
                    postRefresh();
                    LegacyCacheRepairEngine.repair(group);
                    postRefresh();
                    if (LegacyCacheRepairEngine.STATE_ERROR.equals(group.state))
                        break;
                    Thread.sleep(650);
                }
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            } finally {
                running = false;
                runOnUiThread(() -> {
                    removeMatchedGroups();
                    refreshList();
                    if (!isFinishing())
                        MsgUtil.showMsg("自动匹配已结束，未确认项请点击手动选择");
                });
            }
        });
    }

    private void openManualSelection(
            LegacyCacheRepairEngine.CacheGroup group) {
        if (running) return;
        if (!isNetworkConnected()) {
            MsgUtil.showMsg("请先连接网络");
            return;
        }
        if (!group.candidates.isEmpty()) {
            showCandidateDialog(group);
            return;
        }
        group.state = LegacyCacheRepairEngine.STATE_SEARCHING;
        group.message = "正在搜索候选";
        refreshList();
        CenterThreadPool.run(() -> {
            try {
                LegacyCacheRepairEngine.loadCandidates(group);
            } catch (Exception e) {
                group.state = LegacyCacheRepairEngine.STATE_ERROR;
                group.message = "搜索失败，请稍后重试";
            }
            runOnUiThread(() -> {
                if (group.candidates.isEmpty()) {
                    group.state = LegacyCacheRepairEngine.STATE_UNRESOLVED;
                    group.message = "未找到候选视频";
                    refreshList();
                    MsgUtil.showMsg("未找到候选视频，旧缓存已保留");
                } else {
                    group.state = LegacyCacheRepairEngine.STATE_UNRESOLVED;
                    group.message = "请手动确认视频";
                    refreshList();
                    showCandidateDialog(group);
                }
            });
        });
    }

    private void showCandidateDialog(
            LegacyCacheRepairEngine.CacheGroup group) {
        if (isFinishing() || group.candidates.isEmpty()) return;
        String[] labels = new String[group.candidates.size()];
        for (int i = 0; i < labels.length; i++)
            labels[i] = group.candidates.get(i).displayText();
        new AlertDialog.Builder(this)
                .setTitle("选择正确的视频")
                .setItems(labels, (dialog, which) ->
                        applyManual(group, group.candidates.get(which)))
                .setNegativeButton("取消", null)
                .show();
    }

    private void applyManual(LegacyCacheRepairEngine.CacheGroup group,
                             LegacyCacheRepairEngine.Candidate candidate) {
        group.state = LegacyCacheRepairEngine.STATE_SEARCHING;
        group.message = "正在写入缓存信息";
        refreshList();
        CenterThreadPool.run(() -> {
            LegacyCacheRepairEngine.applyManual(group, candidate);
            runOnUiThread(() -> {
                removeMatchedGroups();
                refreshList();
                if (LegacyCacheRepairEngine.STATE_MATCHED.equals(group.state))
                    MsgUtil.showMsg("旧缓存信息已补全");
                else MsgUtil.showMsg(group.message);
            });
        });
    }

    private void removeMatchedGroups() {
        ArrayList<LegacyCacheRepairEngine.CacheGroup> remaining =
                new ArrayList<>();
        for (LegacyCacheRepairEngine.CacheGroup group : groups) {
            if (!LegacyCacheRepairEngine.STATE_MATCHED.equals(group.state))
                remaining.add(group);
        }
        groups = remaining;
    }

    private void postRefresh() {
        runOnUiThread(() -> {
            if (!isFinishing()) refreshList();
        });
    }

    private boolean isNetworkConnected() {
        ConnectivityManager manager = (ConnectivityManager)
                getSystemService(Context.CONNECTIVITY_SERVICE);
        if (manager == null) return false;
        NetworkInfo info = manager.getActiveNetworkInfo();
        return info != null && info.isConnected();
    }

    @Override
    protected void onDestroy() {
        running = false;
        super.onDestroy();
    }
}
