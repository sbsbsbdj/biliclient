package com.RobinNotBad.BiliClient.activity.video.local;

import android.annotation.SuppressLint;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.os.Bundle;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.adapter.video.LocalPageChooseAdapter;
import com.RobinNotBad.BiliClient.api.PlayerApi;
import com.RobinNotBad.BiliClient.helper.sql.CacheCategoryStore;
import com.RobinNotBad.BiliClient.helper.sql.LocalPlaybackStore;
import com.RobinNotBad.BiliClient.model.LocalEpisode;
import com.RobinNotBad.BiliClient.model.LocalPlaybackProgress;
import com.RobinNotBad.BiliClient.model.PlayerData;
import com.RobinNotBad.BiliClient.ui.widget.recycler.CustomLinearManager;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.FileUtil;
import com.RobinNotBad.BiliClient.util.LocalCacheScanner;
import com.RobinNotBad.BiliClient.util.MsgUtil;

import java.io.File;
import java.util.ArrayList;
import java.util.Map;

public class LocalPageChooseActivity extends BaseActivity {
    private static final long DOUBLE_LONG_PRESS_TIMEOUT = 4000;

    private String pendingEpisodeKey;
    private long pendingTimestamp;
    private String cacheKey;
    private final ArrayList<LocalEpisode> episodes = new ArrayList<>();
    private LocalPageChooseAdapter adapter;

    @SuppressLint("MissingInflatedId")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_simple_list);
        RecyclerView recyclerView = findViewById(R.id.recyclerView);
        findViewById(R.id.top).setOnClickListener(view -> finish());
        ((TextView) findViewById(R.id.pageName)).setText("请选择分页");

        Intent intent = getIntent();
        cacheKey = intent.getStringExtra("cacheKey");
        ArrayList<LocalEpisode> loaded =
                intent.getParcelableArrayListExtra("episodes");
        if (cacheKey == null || loaded == null) {
            finish();
            return;
        }
        episodes.addAll(loaded);

        adapter = new LocalPageChooseAdapter(this);
        adapter.setOnItemClickListener(this::playEpisode);
        adapter.setOnItemLongClickListener(this::handleEpisodeLongPress);
        recyclerView.setLayoutManager(new CustomLinearManager(this));
        recyclerView.setAdapter(adapter);
        adapter.submitList(new ArrayList<>(episodes));
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (adapter == null) return;
        Map<String, LocalPlaybackProgress> progressMap;
        try {
            progressMap = LocalPlaybackStore.getProgressForCache(cacheKey);
        } catch (Exception ignored) {
            progressMap = new java.util.HashMap<>();
        }
        for (LocalEpisode episode : episodes) {
            LocalPlaybackProgress progress = progressMap.get(episode.episodeKey);
            if (progress == null) {
                episode.positionMs = 0;
                episode.durationMs = 0;
                episode.completed = false;
            } else {
                episode.positionMs = progress.positionMs;
                episode.durationMs = progress.durationMs;
                episode.completed = progress.completed;
            }
        }
        adapter.submitList(new ArrayList<>(episodes));
    }

    private void playEpisode(LocalEpisode episode) {
        PlayerData playerData = new PlayerData(PlayerData.TYPE_LOCAL);
        playerData.videoUrl = episode.mediaPath;
        playerData.danmakuUrl = episode.danmakuPath;
        playerData.title = episode.title;
        playerData.aid = episode.aid;
        playerData.cid = episode.cid;
        playerData.progress = (int) episode.positionMs;
        playerData.localPlaybackKey = LocalPlaybackStore.progressKey(cacheKey, episode);
        playerData.localCacheKey = cacheKey;
        playerData.localEpisodeKey = episode.episodeKey;
        try {
            Intent player = PlayerApi.jumpToPlayer(playerData);
            if (episode.mediaPath.endsWith("audio.m4a"))
                player.putExtra("audio_only", true);
            startActivity(player);
        } catch (ActivityNotFoundException e) {
            MsgUtil.showMsg("没有找到播放器，请检查是否安装");
        }
    }

    private void handleEpisodeLongPress(LocalEpisode episode) {
        long now = System.currentTimeMillis();
        if (episode.episodeKey.equals(pendingEpisodeKey)
                && now - pendingTimestamp < DOUBLE_LONG_PRESS_TIMEOUT) {
            pendingEpisodeKey = null;
            pendingTimestamp = 0;
            deleteEpisode(episode);
            return;
        }
        pendingEpisodeKey = episode.episodeKey;
        pendingTimestamp = now;
        MsgUtil.showMsg("再次长按删除");
    }

    private void deleteEpisode(LocalEpisode episode) {
        CenterThreadPool.run(() -> {
            try {
                File root = FileUtil.getVideoDownloadPath();
                File parentFolder = new File(root, cacheKey);
                File episodeFolder = new File(parentFolder, episode.episodeKey);
                File target = episode.episodeKey.equals("single")
                        ? parentFolder : episodeFolder;
                if (target.exists()) FileUtil.deleteFolder(target);
                boolean deleted = !target.exists();
                if (!deleted) {
                    runOnUiThread(() -> MsgUtil.showMsg("分页文件删除失败，缓存记录已保留"));
                    return;
                }

                LocalPlaybackStore.deleteEpisodeProgress(cacheKey, episode.episodeKey);
                LocalCacheScanner.invalidateFiles();
                runOnUiThread(() -> {
                    episodes.remove(episode);
                    adapter.submitList(new ArrayList<>(episodes));
                    if (episodes.isEmpty()) {
                        if (parentFolder.exists()) FileUtil.deleteFolder(parentFolder);
                        if (!parentFolder.exists()) {
                            CacheCategoryStore.removeVideo(cacheKey);
                            LocalCacheScanner.invalidateFiles();
                        }
                    }
                    MsgUtil.showMsg("删除成功");
                });
            } catch (Exception e) {
                runOnUiThread(() -> MsgUtil.err("删除分页失败", e));
            }
        });
    }
}
