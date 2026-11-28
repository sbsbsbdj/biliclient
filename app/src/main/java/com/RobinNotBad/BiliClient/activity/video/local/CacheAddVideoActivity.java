package com.RobinNotBad.BiliClient.activity.video.local;

import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.adapter.video.CacheAddVideoAdapter;
import com.RobinNotBad.BiliClient.helper.sql.CacheCategoryStore;
import com.RobinNotBad.BiliClient.model.LocalVideo;
import com.RobinNotBad.BiliClient.ui.widget.recycler.CustomLinearManager;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.FileUtil;
import com.RobinNotBad.BiliClient.util.LocalCacheScanner;
import com.RobinNotBad.BiliClient.util.MsgUtil;

import java.util.ArrayList;

public class CacheAddVideoActivity extends BaseActivity {
    private RecyclerView recyclerView;
    private SwipeRefreshLayout swipeRefreshLayout;
    private TextView emptyTip;
    private CacheAddVideoAdapter adapter;
    private final ArrayList<LocalVideo> videos = new ArrayList<>();
    private long categoryId;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_simple_refresh);
        categoryId = getIntent().getLongExtra("categoryId",
                CacheCategoryStore.UNCLASSIFIED);
        String categoryName = getIntent().getStringExtra("categoryName");

        TextView pageName = findViewById(R.id.pageName);
        pageName.setText("添加到" + (categoryName == null ? "分类" : categoryName));
        findViewById(R.id.top).setOnClickListener(view -> finish());

        recyclerView = findViewById(R.id.recyclerView);
        swipeRefreshLayout = findViewById(R.id.swipeRefreshLayout);
        swipeRefreshLayout.setEnabled(false);
        emptyTip = findViewById(R.id.emptyTip);
        emptyTip.setText("没有未分类的缓存视频");
        recyclerView.setLayoutManager(new CustomLinearManager(this));
        adapter = new CacheAddVideoAdapter(this, videos, this::addVideo);
        recyclerView.setAdapter(adapter);

        if (!FileUtil.checkStoragePermission())
            FileUtil.requestStoragePermission(this);
        loadVideos();
    }

    private void loadVideos() {
        CenterThreadPool.run(() -> {
            ArrayList<LocalVideo> unclassified = new ArrayList<>();
            for (LocalVideo video : LocalCacheScanner.scan()) {
                if (video.categoryId == CacheCategoryStore.UNCLASSIFIED)
                    unclassified.add(video);
            }
            runOnUiThread(() -> {
                videos.clear();
                videos.addAll(unclassified);
                adapter.notifyDataSetChanged();
                boolean empty = videos.isEmpty();
                emptyTip.setVisibility(empty ? View.VISIBLE : View.GONE);
                recyclerView.setVisibility(empty ? View.GONE : View.VISIBLE);
            });
        });
    }

    private void addVideo(LocalVideo video) {
        CenterThreadPool.run(() -> {
            CacheCategoryStore.assignVideo(video.cacheKey, categoryId, video.cover);
            runOnUiThread(() -> {
                int position = videos.indexOf(video);
                if (position >= 0) {
                    videos.remove(position);
                    adapter.notifyItemRemoved(position);
                    adapter.notifyItemRangeChanged(position, videos.size() - position);
                }
                boolean empty = videos.isEmpty();
                emptyTip.setVisibility(empty ? View.VISIBLE : View.GONE);
                recyclerView.setVisibility(empty ? View.GONE : View.VISIBLE);
                MsgUtil.showMsg("已添加到当前分类");
            });
        });
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 100 && FileUtil.checkStoragePermission())
            loadVideos();
    }
}
