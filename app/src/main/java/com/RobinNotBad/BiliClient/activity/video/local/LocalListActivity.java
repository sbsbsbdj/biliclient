package com.RobinNotBad.BiliClient.activity.video.local;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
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
import com.RobinNotBad.BiliClient.model.LocalPlaybackProgress;
import com.RobinNotBad.BiliClient.model.LocalVideo;
import com.RobinNotBad.BiliClient.util.FileUtil;
import com.RobinNotBad.BiliClient.util.LocalCacheScanner;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.ToolsUtil;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class LocalListActivity extends InstanceActivity {
    private static final long DOUBLE_LONG_PRESS_TIMEOUT = 4000L;
    private static final long DRAG_HOVER_INTERVAL_MS = 80L;

    private final ExecutorService cacheExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "local-cache-page");
        thread.setDaemon(true);
        return thread;
    });
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private SwipeRefreshLayout swipeRefreshLayout;
    private RecyclerView recyclerView;
    private LocalVideoAdapter adapter;
    private ItemTouchHelper itemTouchHelper;
    private DragCallback dragCallback;
    private TextView emptyTip;
    private long categoryId;
    private String categoryName;
    private final ArrayList<CacheCategory> categories = new ArrayList<>();
    private final ArrayList<LocalVideo> visibleVideos = new ArrayList<>();
    private boolean started;
    private boolean destroyed;
    private boolean refreshRunning;
    private boolean refreshQueued;
    private boolean queuedForceFiles;
    private int refreshVersion;
    private long loadedFileRevision = -1L;
    private long loadedMetadataRevision = -1L;
    private String openedVideoKey;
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
        requestRefresh(false, false);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!started || destroyed) return;
        clearPendingLongPress();
        boolean revisionsChanged =
                loadedFileRevision != LocalCacheScanner.getFileRevision()
                        || loadedMetadataRevision
                        != LocalCacheScanner.getMetadataRevision();
        if (revisionsChanged) {
            openedVideoKey = null;
            requestRefresh(false, false);
        } else if (openedVideoKey != null) {
            String cacheKey = openedVideoKey;
            openedVideoKey = null;
            refreshVideoProgress(cacheKey);
        }
    }

    @Override
    protected void onPause() {
        clearPendingLongPress();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        clearPendingLongPress();
        mainHandler.removeCallbacksAndMessages(null);
        cacheExecutor.shutdownNow();
        if (adapter != null) adapter.release();
        super.onDestroy();
    }

    private void requestRefresh(boolean forceFiles, boolean showIndicator) {
        if (destroyed) return;
        clearPendingLongPress();
        if (showIndicator && swipeRefreshLayout != null)
            swipeRefreshLayout.setRefreshing(true);
        if (refreshRunning) {
            refreshQueued = true;
            queuedForceFiles |= forceFiles;
            return;
        }
        launchRefresh(forceFiles);
    }

    private void launchRefresh(final boolean forceFiles) {
        refreshRunning = true;
        final int version = ++refreshVersion;
        cacheExecutor.execute(() -> loadAndPostRefresh(version, forceFiles));
    }

    private void loadAndPostRefresh(final int version,
                                    final boolean forceFiles) {
        try {
            final LocalCacheScanner.Snapshot snapshot =
                    LocalCacheScanner.loadSnapshot(forceFiles);
            final DisplayData data = snapshot.isCurrent()
                    ? buildDisplayData(snapshot) : null;
            mainHandler.post(() -> onRefreshFinished(version, data,
                    snapshot, null));
        } catch (Exception error) {
            mainHandler.post(() -> onRefreshFinished(version, null,
                    null, error));
        }
    }

    private void onRefreshFinished(int version, DisplayData data,
                                   LocalCacheScanner.Snapshot snapshot,
                                   Exception error) {
        if (destroyed || version != refreshVersion) return;
        refreshRunning = false;
        if (error != null) {
            MsgUtil.showMsg("缓存读取失败");
            if (!started) {
                started = true;
                checkEmpty();
            }
            if (refreshQueued) {
                boolean forceNext = queuedForceFiles;
                refreshQueued = false;
                queuedForceFiles = false;
                launchRefresh(forceNext);
                return;
            }
            finishRefreshing();
            return;
        }
        if (data != null && snapshot != null && snapshot.isCurrent()) {
            loadedFileRevision = snapshot.fileRevision;
            loadedMetadataRevision = snapshot.metadataRevision;
            openedVideoKey = null;
            showData(data.categories, data.videos, data.order);
            if (refreshQueued && queuedForceFiles) {
                refreshQueued = false;
                queuedForceFiles = false;
                launchRefresh(true);
                return;
            }
            refreshQueued = false;
            queuedForceFiles = false;
            finishRefreshing();
            return;
        }
        boolean forceNext = queuedForceFiles;
        refreshQueued = false;
        queuedForceFiles = false;
        launchRefresh(forceNext);
    }

    private void finishRefreshing() {
        if (swipeRefreshLayout != null && !refreshRunning && !refreshQueued)
            swipeRefreshLayout.setRefreshing(false);
    }

    private void refreshVideoProgress(final String cacheKey) {
        if (destroyed || cacheKey == null) return;
        final int version = refreshVersion;
        cacheExecutor.execute(() -> {
            final Map<String, LocalPlaybackProgress> progress;
            try {
                progress = LocalPlaybackStore.getProgressForCache(cacheKey);
            } catch (Exception ignored) {
                return;
            }
            mainHandler.post(() -> {
                if (destroyed || version != refreshVersion) return;
                for (LocalVideo video : visibleVideos) {
                    if (cacheKey.equals(video.cacheKey)) {
                        LocalCacheScanner.applyEpisodeProgress(video, progress);
                        break;
                    }
                }
                if (adapter != null)
                    adapter.applyVideoProgress(cacheKey, progress);
            });
        });
    }

    private DisplayData buildDisplayData(
            LocalCacheScanner.Snapshot snapshot) {
        ArrayList<LocalVideo> scanned = snapshot.videos;
        ArrayList<CacheCategory> allCategories = snapshot.categories;
        Map<Long, ArrayList<LocalVideo>> videosByCategory = new HashMap<>();
        for (LocalVideo video : scanned) {
            ArrayList<LocalVideo> list = videosByCategory.get(video.categoryId);
            if (list == null) {
                list = new ArrayList<>();
                videosByCategory.put(video.categoryId, list);
            }
            list.add(video);
        }
        Map<Long, Map<String, Integer>> videoOrders = snapshot.videoOrders;
        for (Map.Entry<Long, ArrayList<LocalVideo>> entry
                : videosByCategory.entrySet()) {
            final Map<String, Integer> videoOrder =
                    videoOrders.get(entry.getKey());
            Collections.sort(entry.getValue(), (left, right) -> {
                Integer leftOrder = videoOrder == null
                        ? null : videoOrder.get(left.cacheKey);
                Integer rightOrder = videoOrder == null
                        ? null : videoOrder.get(right.cacheKey);
                if (leftOrder != null || rightOrder != null) {
                    if (leftOrder == null) return 1;
                    if (rightOrder == null) return -1;
                    if (!leftOrder.equals(rightOrder))
                        return leftOrder < rightOrder ? -1 : 1;
                }
                return left.title.compareToIgnoreCase(right.title);
            });
        }

        Map<Long, ArrayList<CacheCategory>> childrenByParent = new HashMap<>();
        for (CacheCategory category : allCategories) {
            ArrayList<CacheCategory> children =
                    childrenByParent.get(category.parentId);
            if (children == null) {
                children = new ArrayList<>();
                childrenByParent.put(category.parentId, children);
            }
            children.add(category);
        }

        HashMap<Long, CategorySummary> memo = new HashMap<>();
        for (CacheCategory category : allCategories) {
            CategorySummary summary = summarizeCategory(category.id,
                    childrenByParent, videosByCategory, videoOrders,
                    memo, new HashSet<Long>());
            category.videoCount = summary.videoCount;
            String cover = summary.cover == null ? "" : summary.cover;
            if (!cover.equals(category.cover)) {
                CacheCategoryStore.updateCover(category.id, cover);
                category.cover = cover;
            }
        }

        ArrayList<CacheCategory> pageCategories =
                childrenByParent.get(categoryId);
        if (pageCategories == null) pageCategories = new ArrayList<>();
        ArrayList<LocalVideo> visible = videosByCategory.get(categoryId);
        if (visible == null) visible = new ArrayList<>();
        ArrayList<String> loadedOrder = categoryId
                == CacheCategoryStore.UNCLASSIFIED ? new ArrayList<>() :
                mergePageOrder(pageCategories, visible,
                        videoOrders.get(categoryId));
        return new DisplayData(new ArrayList<>(pageCategories),
                new ArrayList<>(visible), loadedOrder,
                snapshot.fileRevision, snapshot.metadataRevision);
    }

    private CategorySummary summarizeCategory(long categoryId,
                                              Map<Long, ArrayList<CacheCategory>> childrenByParent,
                                              Map<Long, ArrayList<LocalVideo>> videosByCategory,
                                              Map<Long, Map<String, Integer>> videoOrders,
                                              Map<Long, CategorySummary> memo,
                                              HashSet<Long> visiting) {
        CategorySummary cached = memo.get(categoryId);
        if (cached != null) return cached;
        CategorySummary summary = new CategorySummary();
        if (!visiting.add(categoryId)) return summary;

        ArrayList<CacheCategory> children = childrenByParent.get(categoryId);
        if (children == null) children = new ArrayList<>();
        ArrayList<LocalVideo> directVideos = videosByCategory.get(categoryId);
        if (directVideos == null) directVideos = new ArrayList<>();
        Map<String, Integer> videoOrder = videoOrders.get(categoryId);
        int childIndex = 0;
        int videoIndex = 0;
        while (childIndex < children.size()
                || videoIndex < directVideos.size()) {
            int childSort = childIndex < children.size()
                    ? children.get(childIndex).sortOrder : Integer.MAX_VALUE;
            int videoSort = videoIndex < directVideos.size()
                    ? videoSortOrder(videoOrder,
                    directVideos.get(videoIndex).cacheKey)
                    : Integer.MAX_VALUE;
            boolean takeChild = childIndex < children.size()
                    && (videoIndex >= directVideos.size()
                    || childSort <= videoSort);
            if (takeChild) {
                CacheCategory child = children.get(childIndex++);
                CategorySummary childSummary = summarizeCategory(child.id,
                        childrenByParent, videosByCategory, videoOrders,
                        memo, visiting);
                summary.videoCount += childSummary.videoCount;
                if (summary.cover.isEmpty()
                        && childSummary.cover != null
                        && !childSummary.cover.isEmpty())
                    summary.cover = childSummary.cover;
            } else {
                LocalVideo video = directVideos.get(videoIndex++);
                summary.videoCount++;
                if (summary.cover.isEmpty() && video.cover != null)
                    summary.cover = video.cover;
            }
        }
        visiting.remove(categoryId);
        memo.put(categoryId, summary);
        return summary;
    }

    private static int videoSortOrder(Map<String, Integer> orderMap,
                                      String cacheKey) {
        if (orderMap == null) return Integer.MAX_VALUE;
        Integer order = orderMap.get(cacheKey);
        return order == null ? Integer.MAX_VALUE : order;
    }

    private static ArrayList<String> mergePageOrder(
            ArrayList<CacheCategory> categories,
            ArrayList<LocalVideo> videos,
            Map<String, Integer> videoOrder) {
        ArrayList<String> result = new ArrayList<>();
        int childIndex = 0;
        int videoIndex = 0;
        while (childIndex < categories.size() || videoIndex < videos.size()) {
            int childSort = childIndex < categories.size()
                    ? categories.get(childIndex).sortOrder : Integer.MAX_VALUE;
            int videoSort = videoIndex < videos.size()
                    ? videoSortOrder(videoOrder,
                    videos.get(videoIndex).cacheKey) : Integer.MAX_VALUE;
            boolean takeChild = childIndex < categories.size()
                    && (videoIndex >= videos.size() || childSort <= videoSort);
            if (takeChild) {
                result.add("category:" + categories.get(childIndex++).id);
            } else {
                result.add("video:" + videos.get(videoIndex++).cacheKey);
            }
        }
        return result;
    }

    private void showData(ArrayList<CacheCategory> loadedCategories,
                          ArrayList<LocalVideo> loadedVideos,
                          ArrayList<String> loadedOrder) {
        categories.clear();
        categories.addAll(loadedCategories);
        visibleVideos.clear();
        visibleVideos.addAll(loadedVideos);

        if (adapter == null) {
            adapter = new LocalVideoAdapter(this,
                    categoryId != CacheCategoryStore.UNCLASSIFIED);
            adapter.setOnPrimaryActionListener(this::onPrimaryCreateClick);
            adapter.setOnCreateSubcategoryListener(
                    this::showCreateSubcategoryDialog);
            adapter.setOnCategoryClickListener(this::openCategory);
            adapter.setOnCategoryLongClickListener(
                    this::handleCategoryLongPress);
            adapter.setOnVideoLongClickListener(
                    this::handleVideoLongPress);
            adapter.setOnVideoOpenListener(
                    video -> openedVideoKey = video.cacheKey);
            adapter.setOnDownloadClickListener(view ->
                    startActivity(new Intent(this, DownloadListActivity.class)));
            recyclerView.setLayoutManager(getLayoutManager());
            recyclerView.setAdapter(adapter);
            recyclerView.addItemDecoration(
                    new DragPlaceholderDecoration());
            dragCallback = new DragCallback();
            recyclerView.setOnTouchListener((view, event) -> {
                if (dragCallback != null)
                    dragCallback.onRecyclerTouch((RecyclerView) view, event);
                return false;
            });
            recyclerView.addOnScrollListener(
                    new RecyclerView.OnScrollListener() {
                        @Override
                        public void onScrolled(@NonNull RecyclerView rv,
                                               int dx, int dy) {
                            if (dragCallback != null)
                                dragCallback.refreshHoverTarget(rv);
                        }
                    });
            itemTouchHelper = new ItemTouchHelper(dragCallback);
            itemTouchHelper.attachToRecyclerView(recyclerView);
            adapter.setOnDragStartListener(holder -> {
                clearPendingLongPress();
                itemTouchHelper.startDrag(holder);
            });
        }
        adapter.submitData(new ArrayList<>(categories),
                new ArrayList<>(visibleVideos), loadedOrder);
        started = true;
        checkEmpty();
    }

    private void showCreateCategoryDialog() {
        showNameDialog("创建分类", "", name ->
                createCategoryAsync(name, -1));
    }

    private void showCreateSubcategoryDialog() {
        if (categoryId == CacheCategoryStore.UNCLASSIFIED) return;
        showNameDialog("新建子分类", "", name ->
                createCategoryAsync(name, categoryId));
    }

    private void createCategoryAsync(final String name,
                                     final long parentId) {
        cacheExecutor.execute(() -> {
            try {
                if (parentId < 0)
                    CacheCategoryStore.createCategory(name);
                else
                    CacheCategoryStore.createCategory(name, parentId);
                mainHandler.post(() -> {
                    if (!destroyed) requestRefresh(false, false);
                });
            } catch (Exception error) {
                mainHandler.post(() -> {
                    if (!destroyed)
                        MsgUtil.showMsg(readableNameError(error));
                });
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
        clearPendingLongPress();
        startActivity(new Intent(this, LocalListActivity.class)
                .putExtra("categoryId", category.id)
                .putExtra("categoryName", category.name));
    }

    private void openCategorySettings(CacheCategory category) {
        startActivity(new Intent(this, LocalCacheCategoryEditActivity.class)
                .putExtra("categoryId", category.id)
                .putExtra("categoryName", category.name));
    }

    private void handleCategoryLongPress(CacheCategory category) {
        long now = SystemClock.elapsedRealtime();
        if (pendingCategoryId == category.id
                && now - pendingCategoryTimestamp
                <= DOUBLE_LONG_PRESS_TIMEOUT) {
            clearPendingLongPress();
            openCategorySettings(category);
            return;
        }
        clearPendingLongPress();
        pendingCategoryId = category.id;
        pendingCategoryTimestamp = now;
        MsgUtil.showMsg("再次长按管理分类；拖动可排序");
    }

    private void handleVideoLongPress(LocalVideo video) {
        long now = SystemClock.elapsedRealtime();
        if (video.cacheKey != null
                && video.cacheKey.equals(pendingVideoKey)
                && now - pendingVideoTimestamp
                <= DOUBLE_LONG_PRESS_TIMEOUT) {
            clearPendingLongPress();
            deleteVideo(video);
            return;
        }
        clearPendingLongPress();
        pendingVideoKey = video.cacheKey;
        pendingVideoTimestamp = now;
        MsgUtil.showMsg("再次长按删除；拖动可排序");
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
        ArrayList<String> orderedKeys = adapter.getOrderedRowKeys();
        categories.clear();
        categories.addAll(orderedCategories);
        visibleVideos.clear();
        visibleVideos.addAll(orderedVideos);
        cacheExecutor.execute(() -> {
            boolean saved = true;
            try {
                if (categoryId == CacheCategoryStore.UNCLASSIFIED) {
                    ArrayList<Long> categoryIds = new ArrayList<>();
                    for (CacheCategory category : orderedCategories)
                        categoryIds.add(category.id);
                    CacheCategoryStore.reorderCategories(categoryIds);
                    ArrayList<String> videoKeys = new ArrayList<>();
                    for (LocalVideo video : orderedVideos)
                        videoKeys.add(video.cacheKey);
                    CacheCategoryStore.reorderVideos(
                            CacheCategoryStore.UNCLASSIFIED, videoKeys);
                } else {
                    CacheCategoryStore.reorderItems(categoryId, orderedKeys);
                }
            } catch (Exception ignored) {
                saved = false;
            }
            final boolean saveResult = saved;
            mainHandler.post(() -> {
                if (destroyed) return;
                MsgUtil.showMsg(saveResult ? "顺序已保存" : "顺序保存失败");
                requestRefresh(false, false);
            });
        });
    }

    private void nestCategory(CacheCategory category, CacheCategory target) {
        ArrayList<CacheCategory> orderedCategories =
                adapter.getOrderedCategories();
        ArrayList<Long> remainingIds = new ArrayList<>();
        for (CacheCategory item : orderedCategories) {
            if (item.id != category.id) remainingIds.add(item.id);
        }
        ArrayList<String> remainingKeys = new ArrayList<>();
        String draggedKey = "category:" + category.id;
        for (String key : adapter.getOrderedRowKeys()) {
            if (!draggedKey.equals(key)) remainingKeys.add(key);
        }
        cacheExecutor.execute(() -> {
            int result;
            try {
                result = CacheCategoryStore.moveCategory(category.id,
                        target.id);
                if (result == CacheCategoryStore.MOVE_RESULT_MOVED) {
                    try {
                        if (categoryId == CacheCategoryStore.UNCLASSIFIED)
                            CacheCategoryStore.reorderCategories(remainingIds);
                        else
                            CacheCategoryStore.reorderItems(categoryId,
                                    remainingKeys);
                    } catch (Exception ignored) {
                    }
                }
            } catch (Exception ignored) {
                result = CacheCategoryStore.MOVE_RESULT_INVALID;
            }
            final int moveResult = result;
            mainHandler.post(() -> {
                if (destroyed) return;
                MsgUtil.showMsg(moveResult == CacheCategoryStore.MOVE_RESULT_MOVED
                        ? "已放入“" + target.name + "”"
                        : moveResultMessage(moveResult,
                        "", "目标分类中已有同名子分类，未移动"));
                requestRefresh(false, false);
            });
        });
    }

    private static String moveResultMessage(int result, String success,
                                            String nameConflict) {
        if (result == CacheCategoryStore.MOVE_RESULT_MOVED)
            return success;
        if (result == CacheCategoryStore.MOVE_RESULT_NAME_CONFLICT)
            return nameConflict;
        if (result == CacheCategoryStore.MOVE_RESULT_CYCLE)
            return "不能移动到自己的子分类中";
        return "无法移动分类";
    }

    private void deleteVideo(final LocalVideo video) {
        cacheExecutor.execute(() -> {
            File directory = new File(FileUtil.getVideoDownloadPath(),
                    video.cacheKey);
            if (directory.exists()) FileUtil.deleteFolder(directory);
            boolean deleted = !directory.exists();
            if (deleted) {
                CacheCategoryStore.removeVideo(video.cacheKey);
                LocalPlaybackStore.deleteCacheProgress(video.cacheKey);
                LocalCacheScanner.invalidateFiles();
            }
            final boolean deletedNow = deleted;
            mainHandler.post(() -> {
                if (destroyed) return;
                if (deletedNow) {
                    MsgUtil.showMsg("缓存视频已删除");
                    requestRefresh(false, false);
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
        runOnMainThread(() -> requestRefresh(true, true));
    }

    /** Used after cache files elsewhere were added or removed. */
    public void onCacheDataChanged() {
        runOnMainThread(() -> {
            if (!destroyed) requestRefresh(false, started);
        });
    }

    private void runOnMainThread(Runnable action) {
        if (Looper.myLooper() == Looper.getMainLooper())
            action.run();
        else
            mainHandler.post(action);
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

    private static final class DisplayData {
        final ArrayList<CacheCategory> categories;
        final ArrayList<LocalVideo> videos;
        final ArrayList<String> order;
        final long fileRevision;
        final long metadataRevision;

        DisplayData(ArrayList<CacheCategory> categories,
                    ArrayList<LocalVideo> videos,
                    ArrayList<String> order,
                    long fileRevision, long metadataRevision) {
            this.categories = categories;
            this.videos = videos;
            this.order = order;
            this.fileRevision = fileRevision;
            this.metadataRevision = metadataRevision;
        }
    }

    private interface NameCallback {
        void onName(String name);
    }

    private static class CategorySummary {
        int videoCount;
        String cover = "";
    }

    private class DragPlaceholderDecoration extends RecyclerView.ItemDecoration {
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final float radius = ToolsUtil.dp2px(6);

        DragPlaceholderDecoration() {
            fillPaint.setColor(0xFF1A1A1A);
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeWidth(ToolsUtil.dp2px(1));
            strokePaint.setColor(0xFF3A3A3A);
            textPaint.setColor(0x99EBE0E2);
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setTextSize(ToolsUtil.sp2px(12));
        }

        @Override
        public void onDraw(@NonNull Canvas canvas,
                           @NonNull RecyclerView parent,
                           @NonNull RecyclerView.State state) {
            if (dragCallback == null) return;
            View dragging = dragCallback.getDraggingView();
            CacheCategory category = dragCallback.getDraggingCategory();
            if (dragging == null || category == null) return;
            float left = dragging.getLeft();
            float right = dragging.getRight();
            float top = dragging.getTop();
            float bottom = dragging.getBottom();
            if (right <= left || bottom <= top) return;
            rect.set(left, top, right, bottom);
            canvas.drawRoundRect(rect, radius, radius, fillPaint);
            canvas.drawRoundRect(rect, radius, radius, strokePaint);
            String label = "移动中：" + category.name;
            float padding = ToolsUtil.dp2px(10);
            canvas.save();
            canvas.clipRect(left + padding, top, right - padding, bottom);
            float baseline = (top + bottom) / 2f
                    - (textPaint.ascent() + textPaint.descent()) / 2f;
            canvas.drawText(label, (left + right) / 2f, baseline, textPaint);
            canvas.restore();
        }
    }

    private class DragCallback extends ItemTouchHelper.Callback {
        private static final float NEST_ZONE_MIN = 0.24f;
        private static final float NEST_ZONE_MAX = 0.76f;
        private View draggingView;
        private CacheCategory draggingCategory;
        private CacheCategory nestTarget;
        private CacheCategory reorderTarget;
        private boolean reorderAfter;
        private boolean moved;
        private float touchX;
        private float touchY;
        private boolean hasTouch;
        private long lastHoverUpdate;

        void onRecyclerTouch(RecyclerView recyclerView, MotionEvent event) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                touchX = event.getX();
                touchY = event.getY();
                hasTouch = true;
                lastHoverUpdate = 0L;
                return;
            }
            if (action == MotionEvent.ACTION_MOVE) {
                touchX = event.getX();
                touchY = event.getY();
                hasTouch = true;
                if (draggingCategory != null)
                    updateHoverTarget(recyclerView, false);
                return;
            }
            if (action == MotionEvent.ACTION_UP
                    || action == MotionEvent.ACTION_CANCEL) {
                touchX = 0f;
                touchY = 0f;
                hasTouch = false;
            }
        }

        void refreshHoverTarget(RecyclerView recyclerView) {
            if (draggingCategory != null && hasTouch)
                updateHoverTarget(recyclerView, false);
        }

        private void updateHoverTarget(RecyclerView recyclerView,
                                       boolean force) {
            long now = SystemClock.elapsedRealtime();
            if (!force && now - lastHoverUpdate < DRAG_HOVER_INTERVAL_MS)
                return;
            lastHoverUpdate = now;
            if (adapter == null || draggingCategory == null) {
                setHoverTargets(null, null, false);
                return;
            }
            View child = recyclerView.findChildViewUnder(touchX, touchY);
            if (child == null || child == draggingView)
                child = findChildUnderFinger(recyclerView);
            if (child == null) {
                setHoverTargets(null, null, false);
                return;
            }
            int position = recyclerView.getChildAdapterPosition(child);
            if (position == RecyclerView.NO_POSITION) {
                setHoverTargets(null, null, false);
                return;
            }
            CacheCategory category = adapter.getCategoryAt(position);
            if (category == null || category.id == draggingCategory.id) {
                setHoverTargets(null, null, false);
                return;
            }
            int height = child.getHeight();
            if (height <= 0) {
                setHoverTargets(null, null, false);
                return;
            }
            float top = child.getTop() + child.getTranslationY();
            float relativeY = (touchY - top) / height;
            if (relativeY >= NEST_ZONE_MIN
                    && relativeY <= NEST_ZONE_MAX) {
                setHoverTargets(category, null, false);
            } else {
                setHoverTargets(null, category, relativeY > 0.5f);
            }
        }

        private View findChildUnderFinger(RecyclerView recyclerView) {
            for (int i = recyclerView.getChildCount() - 1; i >= 0; i--) {
                View child = recyclerView.getChildAt(i);
                if (child == draggingView) continue;
                float left = child.getLeft() + child.getTranslationX();
                float right = child.getRight() + child.getTranslationX();
                float top = child.getTop() + child.getTranslationY();
                float bottom = child.getBottom() + child.getTranslationY();
                if (touchX >= left && touchX <= right
                        && touchY >= top && touchY <= bottom)
                    return child;
            }
            return null;
        }

        private void setHoverTargets(CacheCategory nest, CacheCategory reorder,
                                     boolean after) {
            boolean sameNest = nestTarget == null
                    ? nest == null
                    : nest != null && nestTarget.id == nest.id;
            boolean sameReorder = reorderTarget == null
                    ? reorder == null
                    : reorder != null && reorderTarget.id == reorder.id;
            if (sameNest && sameReorder
                    && (reorder == null || reorderAfter == after))
                return;
            nestTarget = nest;
            reorderTarget = reorder;
            reorderAfter = after;
            if (!sameNest && adapter != null)
                adapter.setNestTarget(nest == null ? -1 : nest.id);
            if (draggingView != null)
                draggingView.setAlpha(1f);
        }

        private void resetHoverTargets() {
            lastHoverUpdate = 0L;
            setHoverTargets(null, null, false);
        }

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
        public float getMoveThreshold(@NonNull RecyclerView.ViewHolder viewHolder) {
            return 0.18f;
        }

        @Override
        public int interpolateOutOfBoundsScroll(
                @NonNull RecyclerView recyclerView,
                int viewSize, int viewSizeOutOfBounds,
                int totalSize, long msSinceStartScroll) {
            if (draggingCategory != null && reorderTarget != null) {
                float edge = ToolsUtil.dp2px(14);
                if (touchY > edge
                        && touchY < recyclerView.getHeight() - edge)
                    return 0;
            }
            return super.interpolateOutOfBoundsScroll(recyclerView,
                    viewSize, viewSizeOutOfBounds, totalSize,
                    msSinceStartScroll);
        }

        @Override
        public boolean onMove(@NonNull RecyclerView recyclerView,
                              @NonNull RecyclerView.ViewHolder viewHolder,
                              @NonNull RecyclerView.ViewHolder target) {
            int from = viewHolder.getAdapterPosition();
            int to = target.getAdapterPosition();
            if (adapter == null || !adapter.canMoveBetween(from, to))
                return false;
            if (draggingCategory != null && hasTouch) {
                updateHoverTarget(recyclerView, true);
            }
            if (draggingCategory != null) {
                if (adapter.getCategoryAt(to) != null
                        || nestTarget != null)
                    return false;
            }
            adapter.moveRow(from, to);
            if (!moved) {
                moved = true;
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
                adapter.cancelPendingDataUpdate();
                resetHoverTargets();
                draggingCategory = adapter.getCategoryAt(position);
                draggingView = holder.itemView;
                moved = false;
                if (recyclerView != null) recyclerView.invalidate();
            }
            super.onSelectedChanged(holder, actionState);
        }

        @Override
        public void clearView(@NonNull RecyclerView recyclerView,
                              @NonNull RecyclerView.ViewHolder viewHolder) {
            super.clearView(recyclerView, viewHolder);
            CacheCategory category = draggingCategory;
            CacheCategory target = nestTarget;
            CacheCategory reorder = reorderTarget;
            boolean after = reorderAfter;
            boolean wasMoved = moved;
            resetHoverTargets();
            if (draggingView != null) draggingView.setAlpha(1f);
            draggingView = null;
            draggingCategory = null;
            moved = false;
            hasTouch = false;
            if (recyclerView != null) recyclerView.invalidate();
            if (category != null && target != null
                    && target.id != category.id) {
                nestCategory(category, target);
            } else if (category != null && reorder != null
                    && reorder.id != category.id) {
                boolean reordered = adapter != null
                        && adapter.moveCategoryNextTo(category.id,
                        reorder.id, after);
                if (reordered || wasMoved) persistCurrentOrder();
            } else if (wasMoved) {
                persistCurrentOrder();
            }
        }

        View getDraggingView() {
            return draggingView;
        }

        CacheCategory getDraggingCategory() {
            return draggingCategory;
        }
    }
}
