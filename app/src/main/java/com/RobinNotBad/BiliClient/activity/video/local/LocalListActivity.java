package com.RobinNotBad.BiliClient.activity.video.local;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.InstanceActivity;
import com.RobinNotBad.BiliClient.adapter.video.LocalVideoAdapter;
import com.RobinNotBad.BiliClient.helper.sql.CacheCategoryStore;
import com.RobinNotBad.BiliClient.helper.sql.LocalPlaybackStore;
import com.RobinNotBad.BiliClient.model.CacheCategory;
import com.RobinNotBad.BiliClient.model.LocalVideo;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.FileUtil;
import com.RobinNotBad.BiliClient.util.LocalCacheScanner;
import com.RobinNotBad.BiliClient.util.MsgUtil;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class LocalListActivity extends InstanceActivity {
    private static final long DOUBLE_LONG_PRESS_TIMEOUT = 4000;

    private SwipeRefreshLayout swipeRefreshLayout;
    private RecyclerView recyclerView;
    private LocalVideoAdapter adapter;
    private ItemTouchHelper itemTouchHelper;
    private TextView emptyTip;
    private long categoryId;
    private String categoryName;
    private final ArrayList<CacheCategory> categories = new ArrayList<>();
    private final ArrayList<LocalVideo> visibleVideos = new ArrayList<>();
    private boolean started;
    private String pendingVideoKey;
    private long pendingVideoTimestamp;
    private long pendingCategoryId = -1;
    private long pendingCategoryTimestamp;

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
                Integer count = counts.get(video.categoryId);
                counts.put(video.categoryId, count == null ? 1 : count + 1);
            }
            for (CacheCategory category : loadedCategories) {
                Integer count = counts.get(category.id);
                category.videoCount = count == null ? 0 : count;
            }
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
            Map<String, Integer> videoOrder =
                    CacheCategoryStore.getVideoOrder(categoryId);
            Collections.sort(visible, (left, right) -> {
                Integer leftOrder = videoOrder.get(left.cacheKey);
                Integer rightOrder = videoOrder.get(right.cacheKey);
                if (leftOrder != null || rightOrder != null) {
                    if (leftOrder == null) return 1;
                    if (rightOrder == null) return -1;
                    if (!leftOrder.equals(rightOrder))
                        return leftOrder < rightOrder ? -1 : 1;
                }
                return left.title.compareToIgnoreCase(right.title);
            });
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
            adapter = new LocalVideoAdapter(this,
                    categoryId != CacheCategoryStore.UNCLASSIFIED);
            adapter.setOnPrimaryActionListener(this::onPrimaryCreateClick);
            adapter.setOnCategoryClickListener(this::openCategory);
            adapter.setOnDownloadClickListener(view ->
                    startActivity(new Intent(this, DownloadListActivity.class)));
            recyclerView.setLayoutManager(getLayoutManager());
            recyclerView.setAdapter(adapter);
            itemTouchHelper = new ItemTouchHelper(new DragCallback());
            itemTouchHelper.attachToRecyclerView(recyclerView);
            adapter.setOnDragStartListener(holder ->
                    itemTouchHelper.startDrag(holder));
        }
        adapter.submitData(new ArrayList<>(categories), new ArrayList<>(visibleVideos));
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

    private void openCategory(CacheCategory category) {
        startActivity(new Intent(this, LocalListActivity.class)
                .putExtra("categoryId", category.id)
                .putExtra("categoryName", category.name));
    }

    private void showCategoryActions(CacheCategory category) {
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

    private void handleVideoLongPressRelease(LocalVideo video) {
        long now = System.currentTimeMillis();
        if (video.cacheKey.equals(pendingVideoKey)
                && now - pendingVideoTimestamp <= DOUBLE_LONG_PRESS_TIMEOUT) {
            pendingVideoKey = null;
            pendingVideoTimestamp = 0;
            pendingCategoryId = -1;
            if (categoryId == CacheCategoryStore.UNCLASSIFIED)
                deleteVideo(video);
            else
                removeVideoFromCategory(video);
            return;
        }

        pendingVideoKey = video.cacheKey;
        pendingVideoTimestamp = now;
        pendingCategoryId = -1;
        MsgUtil.showMsg(categoryId == CacheCategoryStore.UNCLASSIFIED
                ? "再次长按删除；拖动可排序" : "再次长按移出；拖动可排序");
    }

    private void handleCategoryLongPressRelease(CacheCategory category) {
        long now = System.currentTimeMillis();
        if (category.id == pendingCategoryId
                && now - pendingCategoryTimestamp
                <= DOUBLE_LONG_PRESS_TIMEOUT) {
            pendingCategoryId = -1;
            pendingCategoryTimestamp = 0;
            pendingVideoKey = null;
            showCategoryActions(category);
            return;
        }
        pendingCategoryId = category.id;
        pendingCategoryTimestamp = now;
        pendingVideoKey = null;
        MsgUtil.showMsg("再次长按管理分类；拖动可排序");
    }

    private void clearPendingLongPress() {
        pendingVideoKey = null;
        pendingVideoTimestamp = 0;
        pendingCategoryId = -1;
        pendingCategoryTimestamp = 0;
    }

    private void persistCurrentOrder() {
        ArrayList<CacheCategory> orderedCategories =
                adapter.getOrderedCategories();
        ArrayList<LocalVideo> orderedVideos = adapter.getOrderedVideos();
        categories.clear();
        categories.addAll(orderedCategories);
        visibleVideos.clear();
        visibleVideos.addAll(orderedVideos);
        CenterThreadPool.run(() -> {
            if (categoryId == CacheCategoryStore.UNCLASSIFIED) {
                ArrayList<Long> categoryIds = new ArrayList<>();
                for (CacheCategory category : orderedCategories)
                    categoryIds.add(category.id);
                CacheCategoryStore.reorderCategories(categoryIds);
            }
            ArrayList<String> videoKeys = new ArrayList<>();
            for (LocalVideo video : orderedVideos)
                videoKeys.add(video.cacheKey);
            CacheCategoryStore.reorderVideos(categoryId, videoKeys);
        });
        MsgUtil.showMsg("顺序已保存");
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
            if (deleted) {
                CacheCategoryStore.removeVideo(video.cacheKey);
                LocalPlaybackStore.deleteCacheProgress(video.cacheKey);
            }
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

    private class DragCallback extends ItemTouchHelper.Callback {
        private CacheCategory draggingCategory;
        private LocalVideo draggingVideo;
        private boolean moved;

        @Override
        public int getMovementFlags(@NonNull RecyclerView recyclerView,
                                    @NonNull RecyclerView.ViewHolder viewHolder) {
            int position = viewHolder.getAdapterPosition();
            if (adapter == null || !adapter.isMovablePosition(position))
                return makeMovementFlags(0, 0);
            return makeMovementFlags(ItemTouchHelper.UP
                    | ItemTouchHelper.DOWN, 0);
        }

        @Override
        public boolean canDropOver(@NonNull RecyclerView recyclerView,
                                   @NonNull RecyclerView.ViewHolder current,
                                   @NonNull RecyclerView.ViewHolder target) {
            return adapter != null && adapter.canMoveBetween(
                    current.getAdapterPosition(), target.getAdapterPosition());
        }

        @Override
        public boolean onMove(@NonNull RecyclerView recyclerView,
                              @NonNull RecyclerView.ViewHolder viewHolder,
                              @NonNull RecyclerView.ViewHolder target) {
            int from = viewHolder.getAdapterPosition();
            int to = target.getAdapterPosition();
            if (adapter == null || !adapter.canMoveBetween(from, to))
                return false;
            adapter.moveRow(from, to);
            if (!moved) {
                moved = true;
                clearPendingLongPress();
            }
            return true;
        }

        @Override
        public void onSwiped(@NonNull RecyclerView.ViewHolder viewHolder,
                             int direction) {
        }

        @Override
        public boolean isLongPressDragEnabled() {
            return false;
        }

        @Override
        public boolean isItemViewSwipeEnabled() {
            return false;
        }

        @Override
        public void onSelectedChanged(@Nullable RecyclerView.ViewHolder holder,
                                      int actionState) {
            if (holder != null
                    && actionState == ItemTouchHelper.ACTION_STATE_DRAG
                    && adapter != null) {
                int position = holder.getAdapterPosition();
                draggingCategory = adapter.getCategoryAt(position);
                draggingVideo = adapter.getVideoAt(position);
                moved = false;
            }
            super.onSelectedChanged(holder, actionState);
        }

        @Override
        public void clearView(@NonNull RecyclerView recyclerView,
                              @NonNull RecyclerView.ViewHolder viewHolder) {
            super.clearView(recyclerView, viewHolder);
            CacheCategory category = draggingCategory;
            LocalVideo video = draggingVideo;
            boolean wasMoved = moved;
            draggingCategory = null;
            draggingVideo = null;
            moved = false;
            if (wasMoved) {
                clearPendingLongPress();
                persistCurrentOrder();
            } else if (category != null) {
                handleCategoryLongPressRelease(category);
            } else if (video != null) {
                handleVideoLongPressRelease(video);
            }
        }
    }
}
