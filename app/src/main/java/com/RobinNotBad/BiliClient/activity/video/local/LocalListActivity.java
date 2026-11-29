package com.RobinNotBad.BiliClient.activity.video.local;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.InstanceActivity;
import com.RobinNotBad.BiliClient.adapter.video.LocalVideoAdapter;
import com.RobinNotBad.BiliClient.helper.sql.CacheCategoryStore;
import com.RobinNotBad.BiliClient.model.CacheCategory;
import com.RobinNotBad.BiliClient.model.LocalVideo;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.FileUtil;
import com.RobinNotBad.BiliClient.util.LocalCacheScanner;
import com.RobinNotBad.BiliClient.util.MsgUtil;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class LocalListActivity extends InstanceActivity {
    private static final long DOUBLE_LONG_PRESS_TIMEOUT = 4000;

    private SwipeRefreshLayout swipeRefreshLayout;
    private RecyclerView recyclerView;
    private LocalVideoAdapter adapter;
    private TextView emptyTip;
    private long categoryId;
    private String categoryName;
    private final ArrayList<CacheCategory> categories = new ArrayList<>();
    private final ArrayList<LocalVideo> visibleVideos = new ArrayList<>();
    private boolean started;
    private String pendingVideoKey;
    private long pendingVideoTimestamp;

    @SuppressLint("MissingInflatedId")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_simple_main_refresh);

        categoryId = getIntent().getLongExtra("categoryId",
                CacheCategoryStore.UNCLASSIFIED);
        categoryName = getIntent().getStringExtra("categoryName");
        if (categoryId == CacheCategoryStore.UNCLASSIFIED)
            setMenuClick();
        else
            findViewById(R.id.top).setOnClickListener(view -> finish());
        recyclerView = findViewById(R.id.recyclerView);
        swipeRefreshLayout = findViewById(R.id.swipeRefreshLayout);
        swipeRefreshLayout.setOnRefreshListener(this::refresh);
        emptyTip = findViewById(R.id.emptyTip);

        TextView pageName = findViewById(R.id.pageName);
        pageName.setText(categoryId == CacheCategoryStore.UNCLASSIFIED
                ? "我的缓存"
                : (categoryName == null ? "缓存分类" : categoryName));
        if (categoryId != CacheCategoryStore.UNCLASSIFIED)
            pageName.setCompoundDrawablesWithIntrinsicBounds(
                    R.drawable.arrow_back, 0, 0, 0);

        if (!FileUtil.checkStoragePermission())
            FileUtil.requestStoragePermission(this);
        loadData();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (started) loadData();
    }

    private void loadData() {
        CenterThreadPool.run(() -> {
            runOnUiThread(() -> swipeRefreshLayout.setRefreshing(true));
            ArrayList<LocalVideo> scanned = LocalCacheScanner.scan();
            ArrayList<CacheCategory> loadedCategories = CacheCategoryStore.getCategories();
            Map<Long, Integer> counts = new HashMap<>();
            for (LocalVideo video : scanned) {
                int count = counts.getOrDefault(video.categoryId, 0);
                counts.put(video.categoryId, count + 1);
            }
            for (CacheCategory category : loadedCategories)
                category.videoCount = counts.getOrDefault(category.id, 0);
            for (CacheCategory category : loadedCategories) {
                String cover = "";
                for (LocalVideo video : scanned) {
                    if (video.categoryId == category.id) {
                        cover = video.cover;
                        break;
                    }
                }
                if (cover.equals(category.cover)) continue;
                CacheCategoryStore.updateCover(category.id, cover);
                category.cover = cover;
            }

            ArrayList<LocalVideo> visible = new ArrayList<>();
            for (LocalVideo video : scanned) {
                if (categoryId == CacheCategoryStore.UNCLASSIFIED) {
                    if (video.categoryId == CacheCategoryStore.UNCLASSIFIED)
                        visible.add(video);
                } else if (video.categoryId == categoryId) {
                    visible.add(video);
                }
            }
            runOnUiThread(() -> showData(loadedCategories, visible));
        });
    }

    private void showData(ArrayList<CacheCategory> loadedCategories,
                          ArrayList<LocalVideo> loadedVideos) {
        categories.clear();
        categories.addAll(loadedCategories);
        visibleVideos.clear();
        visibleVideos.addAll(loadedVideos);

        if (adapter == null) {
            adapter = new LocalVideoAdapter(this, categories, visibleVideos,
                    categoryId != CacheCategoryStore.UNCLASSIFIED);
            adapter.setOnCreateClickListener(this::onPrimaryCreateClick);
            adapter.setOnCategoryClickListener(this::openCategory);
            adapter.setOnCategoryLongClickListener(this::showCategoryActions);
            adapter.setOnVideoLongClickListener(this::handleVideoLongPress);
            adapter.setOnDownloadClickListener(view ->
                    startActivity(new Intent(this, DownloadListActivity.class)));
            recyclerView.setLayoutManager(getLayoutManager());
            recyclerView.setAdapter(adapter);
        } else {
            adapter.notifyDataSetChanged();
        }
        swipeRefreshLayout.setRefreshing(false);
        started = true;
        checkEmpty();
    }

    private void showCreateCategoryDialog() {
        showNameDialog("创建分类", "", name -> {
            try {
                CacheCategoryStore.createCategory(name);
                loadData();
            } catch (Exception e) {
                MsgUtil.showMsg(readableNameError(e));
            }
        });
    }

    private void onPrimaryCreateClick() {
        if (categoryId == CacheCategoryStore.UNCLASSIFIED) {
            showCreateCategoryDialog();
            return;
        }
        startActivity(new Intent(this, CacheAddVideoActivity.class)
                .putExtra("categoryId", categoryId)
                .putExtra("categoryName", categoryName));
    }

    private void openCategory(int position) {
        if (position < 0 || position >= categories.size()) return;
        CacheCategory category = categories.get(position);
        startActivity(new Intent(this, LocalListActivity.class)
                .putExtra("categoryId", category.id)
                .putExtra("categoryName", category.name));
    }

    private void showCategoryActions(int position) {
        if (position < 0 || position >= categories.size()) return;
        CacheCategory category = categories.get(position);
        String[] actions = {"重命名", "删除分类"};
        new AlertDialog.Builder(this)
                .setTitle(category.name)
                .setItems(actions, (dialog, which) -> {
                    if (which == 0) {
                        showNameDialog("重命名分类", category.name, name -> {
                            try {
                                CacheCategoryStore.renameCategory(category.id, name);
                                categoryName = category.id == categoryId ? name : categoryName;
                                loadData();
                            } catch (Exception e) {
                                MsgUtil.showMsg(readableNameError(e));
                            }
                        });
                    } else {
                        deleteCategory(category);
                    }
                }).show();
    }

    private void deleteCategory(CacheCategory category) {
        CenterThreadPool.run(() -> {
            CacheCategoryStore.deleteCategory(category.id);
            runOnUiThread(() -> {
                MsgUtil.showMsg("分类已删除，视频已回到未分类");
                loadData();
            });
        });
    }

    private void handleVideoLongPress(int position) {
        if (position < 0 || position >= visibleVideos.size()) return;
        LocalVideo video = visibleVideos.get(position);
        long now = System.currentTimeMillis();
        if (video.cacheKey.equals(pendingVideoKey)
                && now - pendingVideoTimestamp <= DOUBLE_LONG_PRESS_TIMEOUT) {
            pendingVideoKey = null;
            pendingVideoTimestamp = 0;
            if (categoryId == CacheCategoryStore.UNCLASSIFIED)
                deleteVideo(video);
            else
                removeVideoFromCategory(video);
            return;
        }

        pendingVideoKey = video.cacheKey;
        pendingVideoTimestamp = now;
        MsgUtil.showMsg(categoryId == CacheCategoryStore.UNCLASSIFIED
                ? "再次长按删除" : "再次长按移出分类");
    }

    private void removeVideoFromCategory(LocalVideo video) {
        CenterThreadPool.run(() -> {
            CacheCategoryStore.assignVideo(video.cacheKey,
                    CacheCategoryStore.UNCLASSIFIED, "");
            runOnUiThread(() -> {
                MsgUtil.showMsg("已移出分类");
                loadData();
            });
        });
    }

    private void deleteVideo(LocalVideo video) {
        CenterThreadPool.run(() -> {
            File directory = new File(FileUtil.getVideoDownloadPath(), video.cacheKey);
            if (directory.exists()) FileUtil.deleteFolder(directory);
            boolean deleted = !directory.exists();
            if (deleted) CacheCategoryStore.removeVideo(video.cacheKey);
            runOnUiThread(() -> {
                if (deleted) {
                    MsgUtil.showMsg("缓存视频已删除");
                    loadData();
                } else {
                    MsgUtil.showMsg("视频文件删除失败，缓存记录已保留");
                }
            });
        });
    }

    private void showNameDialog(String title, String initial, NameCallback callback) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(initial);
        input.setSelection(input.length());
        int padding = Math.round(16 * getResources().getDisplayMetrics().density);
        input.setPadding(padding, 0, padding, 0);
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(input)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", (dialog, which) ->
                        callback.onName(input.getText().toString()))
                .show();
    }

    private void checkEmpty() {
        if (emptyTip != null) emptyTip.setVisibility(View.GONE);
        recyclerView.setVisibility(View.VISIBLE);
    }

    public void refresh() {
        if (started) loadData();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 100 && FileUtil.checkStoragePermission())
            recreate();
    }

    private static String readableNameError(Exception error) {
        String message = error.getMessage();
        if (message != null && message.contains("UNIQUE"))
            return "已有同名分类";
        return message == null || message.isEmpty() ? "操作失败" : message;
    }

    private interface NameCallback {
        void onName(String name);
    }
}
