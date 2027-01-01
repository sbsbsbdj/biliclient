package com.RobinNotBad.BiliClient.adapter.video;

import android.annotation.SuppressLint;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.LayoutInflater;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewConfiguration;
import android.view.ViewParent;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.video.local.LocalPageChooseActivity;
import com.RobinNotBad.BiliClient.api.PlayerApi;
import com.RobinNotBad.BiliClient.helper.sql.LocalPlaybackStore;
import com.RobinNotBad.BiliClient.model.CacheCategory;
import com.RobinNotBad.BiliClient.model.LocalEpisode;
import com.RobinNotBad.BiliClient.model.LocalPlaybackProgress;
import com.RobinNotBad.BiliClient.model.LocalVideo;
import com.RobinNotBad.BiliClient.model.PlayerData;
import com.RobinNotBad.BiliClient.util.GlideUtil;
import com.RobinNotBad.BiliClient.util.LocalCacheScanner;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.ToolsUtil;
import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.load.resource.bitmap.RoundedCorners;
import com.bumptech.glide.request.RequestOptions;
import com.google.android.material.card.MaterialCardView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class LocalVideoAdapter extends RecyclerView.Adapter<LocalVideoAdapter.Holder> {
    private static final int TYPE_CREATE = 0;
    private static final int TYPE_DOWNLOAD = 1;
    private static final int TYPE_CATEGORY = 2;
    private static final int TYPE_SECTION = 3;
    private static final int TYPE_VIDEO = 4;
    private static final int TYPE_CREATE_SUB = 5;
    private static final long HOLD_TO_DRAG_MS = 320L;
    // 震动后短暂延迟即视为本次长按已完成（自动回弹），无需等待手指抬起。
    private static final long AUTO_COMMIT_AFTER_VIBRATE_MS = 80L;

    private final Context context;
    private final Context glideContext;
    private final boolean categoryDetail;
    private final Handler dragHandler = new Handler(Looper.getMainLooper());
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService diffExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "local-list-diff");
        thread.setDaemon(true);
        return thread;
    });
    private final HashMap<Long, Integer> categoryPositions = new HashMap<>();
    private final HashMap<String, Integer> videoPositions = new HashMap<>();
    private final int dragTouchSlop;
    private final int dragActivationSlop;
    private ArrayList<Row> rows = new ArrayList<>();
    private int submitToken;
    private boolean released;
    private OnPrimaryActionListener primaryActionListener;
    private OnCategoryActionListener categoryClickListener;
    private OnCategoryActionListener categoryLongClickListener;
    private OnVideoActionListener videoLongClickListener;
    private View.OnClickListener downloadClickListener;
    private OnDragStartListener dragStartListener;
    private OnCreateSubcategoryListener createSubcategoryListener;
    private OnVideoOpenListener videoOpenListener;
    private long nestTargetId = -1;
    private RecyclerView recyclerView;
    private View.OnClickListener rowClickListener;
    private DragTouchListener dragTouchListener;

    public LocalVideoAdapter(Context context, boolean categoryDetail) {
        this.context = context;
        this.glideContext = context.getApplicationContext();
        this.categoryDetail = categoryDetail;
        dragTouchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        dragActivationSlop = Math.max(4, dragTouchSlop / 2);
        rowClickListener = new RowClickListener();
        dragTouchListener = new DragTouchListener();
        setHasStableIds(true);
    }

    public void submitData(ArrayList<CacheCategory> categories,
                           ArrayList<LocalVideo> videos,
                           ArrayList<String> itemOrder) {
        if (released) return;
        final ArrayList<CacheCategory> categorySnapshot = new ArrayList<>(categories);
        final ArrayList<LocalVideo> videoSnapshot = new ArrayList<>(videos);
        final ArrayList<String> orderSnapshot = itemOrder == null
                ? null : new ArrayList<>(itemOrder);
        final ArrayList<Row> oldRows = new ArrayList<>(rows);
        final int token = ++submitToken;
        diffExecutor.execute(() -> {
            final ArrayList<Row> newRows = buildRows(categorySnapshot,
                    videoSnapshot, orderSnapshot);
            final DiffUtil.DiffResult diff = DiffUtil.calculateDiff(
                    new DiffUtil.Callback() {
                        @Override
                        public int getOldListSize() {
                            return oldRows.size();
                        }

                        @Override
                        public int getNewListSize() {
                            return newRows.size();
                        }

                        @Override
                        public boolean areItemsTheSame(int oldPosition,
                                                       int newPosition) {
                            return oldRows.get(oldPosition).key.equals(
                                    newRows.get(newPosition).key);
                        }

                        @Override
                        public boolean areContentsTheSame(int oldPosition,
                                                           int newPosition) {
                            return oldRows.get(oldPosition).contentSignature()
                                    .equals(newRows.get(newPosition)
                                            .contentSignature());
                        }
                    }, true);
            mainHandler.post(() -> {
                if (released || token != submitToken) return;
                rows = newRows;
                rebuildIndexes();
                diff.dispatchUpdatesTo(this);
            });
        });
    }

    /** Drops a pending data replacement before an interactive structural move. */
    public void cancelPendingDataUpdate() {
        submitToken++;
    }

    public void applyVideoProgress(String cacheKey,
                                   Map<String, LocalPlaybackProgress> progress) {
        Integer position = videoPositions.get(cacheKey);
        if (position == null || position < 0 || position >= rows.size()) return;
        Row row = rows.get(position);
        if (row.type != TYPE_VIDEO || !cacheKey.equals(row.video.cacheKey)) return;
        LocalCacheScanner.applyEpisodeProgress(row.video, progress);
        notifyVideoProgressChanged(cacheKey);
    }

    /** Updates only the text of the matching attached video row. */
    public void notifyVideoProgressChanged(String cacheKey) {
        Integer position = videoPositions.get(cacheKey);
        if (position == null || recyclerView == null) return;
        RecyclerView.ViewHolder holder =
                recyclerView.findViewHolderForAdapterPosition(position);
        if (holder instanceof Holder) {
            Holder item = (Holder) holder;
            if (item.extra != null && position >= 0 && position < rows.size())
                item.extra.setText(videoExtraText(rows.get(position).video));
        }
    }

    /** Stops background list work when the owning Activity is destroyed. */
    public void release() {
        released = true;
        submitToken++;
        if (dragTouchListener != null) dragTouchListener.cancelTouch();
        dragHandler.removeCallbacksAndMessages(null);
        mainHandler.removeCallbacksAndMessages(null);
        diffExecutor.shutdownNow();
        recyclerView = null;
    }

    public void setOnPrimaryActionListener(OnPrimaryActionListener listener) {
        primaryActionListener = listener;
    }

    public void setOnCategoryClickListener(OnCategoryActionListener listener) {
        categoryClickListener = listener;
    }

    public void setOnCategoryLongClickListener(OnCategoryActionListener listener) {
        categoryLongClickListener = listener;
    }

    public void setOnVideoLongClickListener(OnVideoActionListener listener) {
        videoLongClickListener = listener;
    }

    public void setOnDownloadClickListener(View.OnClickListener listener) {
        downloadClickListener = listener;
    }

    public void setOnDragStartListener(OnDragStartListener listener) {
        dragStartListener = listener;
    }

    public void setOnCreateSubcategoryListener(
            OnCreateSubcategoryListener listener) {
        createSubcategoryListener = listener;
    }

    public void setOnVideoOpenListener(OnVideoOpenListener listener) {
        videoOpenListener = listener;
    }

    public void setNestTarget(long categoryId) {
        long old = nestTargetId;
        if (old == categoryId) return;
        nestTargetId = categoryId;
        applyNestVisual(old, false);
        applyNestVisual(categoryId, true);
    }

    private void applyNestVisual(long categoryId, boolean nest) {
        if (categoryId <= 0 || recyclerView == null) return;
        Integer position = categoryPositions.get(categoryId);
        if (position == null || position < 0 || position >= rows.size())
            return;
        Row row = rows.get(position);
        if (row.type != TYPE_CATEGORY || row.category.id != categoryId)
            return;
        RecyclerView.ViewHolder holder =
                recyclerView.findViewHolderForAdapterPosition(position);
        if (holder instanceof Holder)
            bindNestVisual((Holder) holder, row.category, nest);
    }

    private void rebuildIndexes() {
        categoryPositions.clear();
        videoPositions.clear();
        for (int i = 0; i < rows.size(); i++) {
            Row row = rows.get(i);
            if (row.type == TYPE_CATEGORY)
                categoryPositions.put(row.category.id, i);
            else if (row.type == TYPE_VIDEO)
                videoPositions.put(row.video.cacheKey, i);
        }
    }

    private void updateIndexesAfterMove(int from, int to) {
        if (from > to) {
            for (int i = to; i <= from; i++) indexRow(i);
        } else {
            for (int i = from; i <= to; i++) indexRow(i);
        }
    }

    private void indexRow(int position) {
        if (position < 0 || position >= rows.size()) return;
        Row row = rows.get(position);
        if (row.type == TYPE_CATEGORY)
            categoryPositions.put(row.category.id, position);
        else if (row.type == TYPE_VIDEO)
            videoPositions.put(row.video.cacheKey, position);
    }

    private void bindNestVisual(Holder item, CacheCategory category,
                                boolean nest) {
        item.title.setText(nest
                ? "松手放入：" + category.name : category.name);
        item.itemView.setScaleX(nest ? 1.06f : 1f);
        item.itemView.setScaleY(nest ? 1.06f : 1f);
        item.itemView.setAlpha(1f);
        if (item.itemView instanceof MaterialCardView) {
            MaterialCardView card = (MaterialCardView) item.itemView;
            card.setStrokeWidth(nest ? ToolsUtil.dp2px(1) : 0);
            if (nest) card.setStrokeColor(0xFFEBE0E2);
        }
    }

    private ArrayList<Row> buildRows(ArrayList<CacheCategory> categories,
                                     ArrayList<LocalVideo> videos,
                                     ArrayList<String> itemOrder) {
        ArrayList<Row> result = new ArrayList<>();
        result.add(Row.special(TYPE_CREATE, categoryDetail
                ? "create:add-video" : "create:category"));
        if (!categoryDetail) {
            result.add(Row.special(TYPE_DOWNLOAD, "download:list"));
            for (CacheCategory category : categories)
                result.add(Row.category(category));
            result.add(Row.section("section:unclassified", videos.size(),
                    "未分类（" + videos.size() + "）"));
        } else {
            result.add(Row.special(TYPE_CREATE_SUB,
                    "create:subcategory"));
            if (itemOrder != null && !itemOrder.isEmpty()) {
                HashMap<String, CacheCategory> categoryByKey = new HashMap<>();
                HashMap<String, LocalVideo> videoByKey = new HashMap<>();
                for (CacheCategory category : categories)
                    categoryByKey.put("category:" + category.id, category);
                for (LocalVideo video : videos)
                    videoByKey.put("video:" + video.cacheKey, video);
                HashSet<String> added = new HashSet<>();
                for (String key : itemOrder) {
                    if (key == null || !added.add(key)) continue;
                    CacheCategory category = categoryByKey.get(key);
                    if (category != null) {
                        result.add(Row.category(category));
                        continue;
                    }
                    LocalVideo video = videoByKey.get(key);
                    if (video != null) result.add(Row.video(video));
                }
                for (CacheCategory category : categories) {
                    String key = "category:" + category.id;
                    if (!added.contains(key)) {
                        result.add(Row.category(category));
                        added.add(key);
                    }
                }
                for (LocalVideo video : videos) {
                    String key = "video:" + video.cacheKey;
                    if (!added.contains(key)) {
                        result.add(Row.video(video));
                        added.add(key);
                    }
                }
            } else {
                for (CacheCategory category : categories)
                    result.add(Row.category(category));
                for (LocalVideo video : videos)
                    result.add(Row.video(video));
            }
            return result;
        }
        for (LocalVideo video : videos) result.add(Row.video(video));
        return result;
    }

    @Override
    public void onAttachedToRecyclerView(@NonNull RecyclerView recyclerView) {
        this.recyclerView = recyclerView;
    }

    @Override
    public void onDetachedFromRecyclerView(@NonNull RecyclerView recyclerView) {
        submitToken++;
        if (dragTouchListener != null) dragTouchListener.cancelTouch();
        dragHandler.removeCallbacksAndMessages(null);
        this.recyclerView = null;
    }

    @Override
    public void onViewRecycled(@NonNull Holder holder) {
        if (dragTouchListener != null)
            dragTouchListener.cancelIfTouching(holder.itemView);
    }

    @Override
    public long getItemId(int position) {
        return rows.get(position).key.hashCode();
    }

    @Override
    public int getItemViewType(int position) {
        return rows.get(position).type;
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        int layout;
        if (viewType == TYPE_CREATE || viewType == TYPE_CREATE_SUB)
            layout = R.layout.cell_create_folder_button;
        else if (viewType == TYPE_DOWNLOAD) layout = R.layout.cell_goto;
        else if (viewType == TYPE_CATEGORY) layout = R.layout.cell_cache_category;
        else if (viewType == TYPE_SECTION) layout = R.layout.cell_cache_section_header;
        else layout = R.layout.cell_video_local;
        Holder holder = new Holder(
                LayoutInflater.from(context).inflate(layout, parent, false),
                viewType);
        if (viewType != TYPE_SECTION)
            holder.itemView.setOnClickListener(rowClickListener);
        if (viewType == TYPE_CATEGORY || viewType == TYPE_VIDEO)
            holder.itemView.setOnTouchListener(dragTouchListener);
        return holder;
    }

    @Override
    public void onBindViewHolder(@NonNull Holder item, int position) {
        Row row = rows.get(position);
        if (row.type == TYPE_CREATE) {
            item.title.setText(categoryDetail ? "+ 添加视频" : "+ 创建分类");
        } else if (row.type == TYPE_CREATE_SUB) {
            item.title.setText("+ 新建子分类");
        } else if (row.type == TYPE_DOWNLOAD) {
            item.title.setText("下载任务");
        } else if (row.type == TYPE_CATEGORY) {
            CacheCategory category = row.category;
            bindNestVisual(item, category, category.id == nestTargetId);
            item.extra.setText(String.valueOf(category.videoCount));
            loadCover(item.cover, category.cover, true);
        } else if (row.type == TYPE_SECTION) {
            item.title.setText(row.sectionLabel);
        } else {
            showVideo(item, row.video);
        }
    }

    private void showVideo(Holder item, LocalVideo video) {
        item.title.setText(video.title);
        item.extra.setText(videoExtraText(video));
        loadCover(item.cover, video.cover, false);
    }

    private String videoExtraText(LocalVideo video) {
        String size = String.format(Locale.CHINA, "%.2f",
                video.size / 1000000f) + "MB";
        String progress = video.progressLabel();
        return progress.isEmpty() ? size : size + " · " + progress;
    }

    private void loadCover(ImageView target, String cover, boolean category) {
        if (cover == null || cover.isEmpty()) {
            Glide.with(glideContext).clear(target);
            target.setImageResource(R.mipmap.placeholder);
            return;
        }
        int width = target.getWidth();
        if (width <= 0) {
            int displayWidth = context.getResources()
                    .getDisplayMetrics().widthPixels;
            width = Math.max(1, Math.round(displayWidth
                    * (category ? 0.34f : 0.42f)));
        }
        int height = target.getHeight();
        if (height <= 0)
            height = Math.max(1, Math.round(width * 9f / 16f));
        Glide.with(glideContext).asDrawable().load(cover)
                .transition(GlideUtil.getTransitionOptions())
                .apply(RequestOptions.bitmapTransform(
                                new RoundedCorners(ToolsUtil.dp2px(5)))
                        .override(width, height))
                .diskCacheStrategy(DiskCacheStrategy.RESOURCE)
                .placeholder(R.mipmap.placeholder)
                .into(target);
    }

    private void playVideo(LocalVideo localVideo) {
        if (localVideo.episodes.isEmpty()) return;
        if (videoOpenListener != null)
            videoOpenListener.onVideoOpen(localVideo);
        if (localVideo.isSingleEpisode()) {
            openEpisode(localVideo, localVideo.firstEpisode());
        } else {
            Intent intent = new Intent(context, LocalPageChooseActivity.class)
                    .putExtra("cacheKey", localVideo.cacheKey)
                    .putExtra("title", localVideo.title)
                    .putParcelableArrayListExtra("episodes", localVideo.episodes);
            context.startActivity(intent);
        }
    }

    private void openEpisode(LocalVideo localVideo, LocalEpisode episode) {
        PlayerData playerData = new PlayerData(PlayerData.TYPE_LOCAL);
        playerData.videoUrl = episode.mediaPath;
        playerData.danmakuUrl = episode.danmakuPath;
        playerData.title = episode.title;
        playerData.aid = episode.aid;
        playerData.cid = episode.cid;
        playerData.progress = (int) episode.positionMs;
        playerData.localPlaybackKey = LocalPlaybackStore.progressKey(
                localVideo.cacheKey, episode);
        playerData.localCacheKey = localVideo.cacheKey;
        playerData.localEpisodeKey = episode.episodeKey;
        try {
            Intent player = PlayerApi.jumpToPlayer(playerData);
            if (episode.mediaPath.endsWith("audio.m4a"))
                player.putExtra("audio_only", true);
            context.startActivity(player);
        } catch (ActivityNotFoundException e) {
            MsgUtil.showMsg("跳转失败");
        }
    }

    @Override
    public int getItemCount() {
        return rows.size();
    }

    public boolean isCategoryPosition(int position) {
        return position >= 0 && position < rows.size()
                && rows.get(position).type == TYPE_CATEGORY;
    }

    public boolean isVideoPosition(int position) {
        return position >= 0 && position < rows.size()
                && rows.get(position).type == TYPE_VIDEO;
    }

    public boolean isMovablePosition(int position) {
        return isCategoryPosition(position) || isVideoPosition(position);
    }

    public boolean canMoveBetween(int fromPosition, int toPosition) {
        if (fromPosition < 0 || toPosition < 0
                || fromPosition >= rows.size() || toPosition >= rows.size())
            return false;
        int fromType = rows.get(fromPosition).type;
        int toType = rows.get(toPosition).type;
        if (categoryDetail)
            return (fromType == TYPE_CATEGORY || fromType == TYPE_VIDEO)
                    && (toType == TYPE_CATEGORY || toType == TYPE_VIDEO);
        return (fromType == TYPE_CATEGORY && toType == TYPE_CATEGORY)
                || (fromType == TYPE_VIDEO && toType == TYPE_VIDEO);
    }

    public void moveRow(int fromPosition, int toPosition) {
        if (!canMoveBetween(fromPosition, toPosition)
                || fromPosition == toPosition) return;
        cancelPendingDataUpdate();
        Row row = rows.remove(fromPosition);
        rows.add(toPosition, row);
        updateIndexesAfterMove(fromPosition, toPosition);
        notifyItemMoved(fromPosition, toPosition);
    }

    public boolean moveCategoryNextTo(long categoryId, long targetCategoryId,
                                      boolean afterTarget) {
        String key = "category:" + categoryId;
        String targetKey = "category:" + targetCategoryId;
        int from = -1;
        int target = -1;
        for (int i = 0; i < rows.size(); i++) {
            Row row = rows.get(i);
            if (key.equals(row.key)) from = i;
            if (targetKey.equals(row.key)) target = i;
        }
        if (from < 0 || target < 0 || from == target) return false;
        Row dragged = rows.remove(from);
        if (from < target) target--;
        int insertion = afterTarget ? target + 1 : target;
        if (insertion < 0) insertion = 0;
        if (insertion > rows.size()) insertion = rows.size();
        rows.add(insertion, dragged);
        if (insertion == from) return false;
        cancelPendingDataUpdate();
        updateIndexesAfterMove(from, insertion);
        notifyItemMoved(from, insertion);
        return true;
    }

    public CacheCategory getCategoryAt(int position) {
        return isCategoryPosition(position)
                ? rows.get(position).category : null;
    }

    public LocalVideo getVideoAt(int position) {
        return isVideoPosition(position)
                ? rows.get(position).video : null;
    }

    public ArrayList<CacheCategory> getOrderedCategories() {
        ArrayList<CacheCategory> result = new ArrayList<>();
        for (Row row : rows) {
            if (row.type == TYPE_CATEGORY) result.add(row.category);
        }
        return result;
    }

    public ArrayList<LocalVideo> getOrderedVideos() {
        ArrayList<LocalVideo> result = new ArrayList<>();
        for (Row row : rows) {
            if (row.type == TYPE_VIDEO) result.add(row.video);
        }
        return result;
    }

    public ArrayList<String> getOrderedRowKeys() {
        ArrayList<String> result = new ArrayList<>();
        for (Row row : rows) {
            if (row.type == TYPE_CATEGORY || row.type == TYPE_VIDEO)
                result.add(row.key);
        }
        return result;
    }

    public interface OnPrimaryActionListener {
        void onPrimaryAction();
    }

    public interface OnCategoryActionListener {
        void onCategoryAction(CacheCategory category);
    }

    public interface OnVideoActionListener {
        void onVideoAction(LocalVideo video);
    }

    public interface OnDragStartListener {
        void onDragStart(RecyclerView.ViewHolder holder);
    }

    public interface OnCreateSubcategoryListener {
        void onCreateSubcategory();
    }

    public interface OnVideoOpenListener {
        void onVideoOpen(LocalVideo video);
    }

    public static class Holder extends RecyclerView.ViewHolder {
        final TextView title;
        final TextView extra;
        final ImageView cover;

        Holder(@NonNull View itemView, int viewType) {
            super(itemView);
            if (viewType == TYPE_SECTION) {
                title = itemView.findViewById(R.id.text_section_header);
                extra = null;
                cover = null;
            } else if (viewType == TYPE_CATEGORY) {
                title = itemView.findViewById(R.id.text_category_name);
                extra = itemView.findViewById(R.id.text_category_count);
                cover = itemView.findViewById(R.id.img_cover);
            } else if (viewType == TYPE_CREATE
                    || viewType == TYPE_CREATE_SUB
                    || viewType == TYPE_DOWNLOAD) {
                title = itemView.findViewById(R.id.text);
                extra = null;
                cover = null;
            } else {
                title = itemView.findViewById(R.id.text_title);
                extra = itemView.findViewById(R.id.text_extra);
                cover = itemView.findViewById(R.id.img_cover);
            }
        }
    }

    private final class RowClickListener implements View.OnClickListener {
        @Override
        public void onClick(View view) {
            if (recyclerView == null) return;
            int position = recyclerView.getChildAdapterPosition(view);
            if (position == RecyclerView.NO_POSITION
                    || position < 0 || position >= rows.size()) return;
            Row row = rows.get(position);
            if (row.type == TYPE_CREATE) {
                if (primaryActionListener != null)
                    primaryActionListener.onPrimaryAction();
            } else if (row.type == TYPE_CREATE_SUB) {
                if (createSubcategoryListener != null)
                    createSubcategoryListener.onCreateSubcategory();
            } else if (row.type == TYPE_DOWNLOAD) {
                if (downloadClickListener != null)
                    downloadClickListener.onClick(view);
            } else if (row.type == TYPE_CATEGORY) {
                if (categoryClickListener != null)
                    categoryClickListener.onCategoryAction(row.category);
            } else if (row.type == TYPE_VIDEO) {
                playVideo(row.video);
            }
        }
    }

    private final class DragTouchListener implements View.OnTouchListener {
        private View touchView;
        private Holder touchHolder;
        private float downX;
        private float downY;
        private boolean pressed;
        private boolean armed;
        private boolean dragging;
        private boolean autoCommitted;
        private final Runnable autoCommitRunnable = () -> {
            if (!pressed || !armed || dragging || autoCommitted
                    || touchView == null || touchHolder == null)
                return;
            Holder holder = touchHolder;
            View view = touchView;
            autoCommitted = true;
            pressed = false;
            armed = false;
            // 与抬手等价的自动回弹：清除按压/系统长按状态，再立即提交本次长按。
            view.cancelLongPress();
            view.setPressed(false);
            notifyLongPress(holder);
        };
        private final Runnable armRunnable = () -> {
            if (!pressed || dragging || touchView == null || touchHolder == null)
                return;
            armed = true;
            vibrateLongPress(touchView);
            ViewParent parent = touchView.getParent();
            if (parent != null)
                parent.requestDisallowInterceptTouchEvent(true);
            dragHandler.removeCallbacks(autoCommitRunnable);
            dragHandler.postDelayed(autoCommitRunnable,
                    AUTO_COMMIT_AFTER_VIBRATE_MS);
        };

        void cancelIfTouching(View view) {
            if (touchView == view) cancelTouch();
        }

        void cancelTouch() {
            pressed = false;
            armed = false;
            dragging = false;
            autoCommitted = false;
            dragHandler.removeCallbacks(armRunnable);
            dragHandler.removeCallbacks(autoCommitRunnable);
            View view = touchView;
            if (view != null) {
                ViewParent parent = view.getParent();
                if (parent != null)
                    parent.requestDisallowInterceptTouchEvent(false);
            }
            touchView = null;
            touchHolder = null;
        }

        private Holder findHolder(View view) {
            if (recyclerView == null) return null;
            RecyclerView.ViewHolder holder =
                    recyclerView.findContainingViewHolder(view);
            return holder instanceof Holder ? (Holder) holder : null;
        }

        private void vibrateLongPress(View view) {
            if (view.performHapticFeedback(
                    HapticFeedbackConstants.LONG_PRESS))
                return;
            Vibrator vibrator = (Vibrator) context.getSystemService(
                    Context.VIBRATOR_SERVICE);
            if (vibrator == null || !vibrator.hasVibrator()) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createOneShot(
                        35, VibrationEffect.DEFAULT_AMPLITUDE));
            } else {
                vibrator.vibrate(35);
            }
        }

        private void startDragNow() {
            Holder holder = touchHolder;
            if (dragging || holder == null
                    || holder.getAdapterPosition() == RecyclerView.NO_POSITION) {
                cancelTouch();
                return;
            }
            cancelTouch();
            dragging = true;
            holder.itemView.cancelLongPress();
            if (dragStartListener != null)
                dragStartListener.onDragStart(holder);
        }

        private void notifyLongPress(Holder holder) {
            int position = holder.getAdapterPosition();
            if (position == RecyclerView.NO_POSITION) return;
            CacheCategory category = LocalVideoAdapter.this.getCategoryAt(position);
            if (category != null) {
                if (categoryLongClickListener != null)
                    categoryLongClickListener.onCategoryAction(category);
                return;
            }
            LocalVideo video = LocalVideoAdapter.this.getVideoAt(position);
            if (video != null && videoLongClickListener != null)
                videoLongClickListener.onVideoAction(video);
        }

        @Override
        public boolean onTouch(View view, MotionEvent event) {
            boolean handled = false;
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    cancelTouch();
                    touchView = view;
                    touchHolder = findHolder(view);
                    if (touchHolder == null) break;
                    downX = event.getX();
                    downY = event.getY();
                    pressed = true;
                    autoCommitted = false;
                    dragHandler.postDelayed(armRunnable, HOLD_TO_DRAG_MS);
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (dragging) break;
                    float dx = event.getX() - downX;
                    float dy = event.getY() - downY;
                    float distanceSquared = dx * dx + dy * dy;
                    if (autoCommitted) {
                        // 自动回弹后仍允许明确拖动来排序；小幅移动吞掉，避免误触滚动。
                        if (distanceSquared
                                > dragTouchSlop * dragTouchSlop)
                            startDragNow();
                        handled = true;
                        break;
                    }
                    if (!pressed) break;
                    if (!armed) {
                        if (distanceSquared
                                > dragTouchSlop * dragTouchSlop)
                            cancelTouch();
                    } else if (distanceSquared
                            > dragActivationSlop * dragActivationSlop) {
                        startDragNow();
                        handled = true;
                    }
                    break;
                case MotionEvent.ACTION_UP:
                    Holder holder = touchHolder;
                    boolean wasAutoCommitted = autoCommitted;
                    boolean longPress = pressed && armed && !dragging
                            && !autoCommitted;
                    cancelTouch();
                    if (wasAutoCommitted) {
                        // 长按已在震动后自动提交，抬手不重复触发，也不触发单击。
                        handled = true;
                    } else if (longPress && holder != null) {
                        view.cancelLongPress();
                        view.setPressed(false);
                        notifyLongPress(holder);
                        handled = true;
                    }
                    break;
                case MotionEvent.ACTION_CANCEL:
                    cancelTouch();
                    break;
                default:
                    break;
            }
            return handled;
        }
    }

    private static class Row {
        final int type;
        final String key;
        final CacheCategory category;
        final LocalVideo video;
        final int sectionCount;
        final String sectionLabel;

        private Row(int type, String key, CacheCategory category,
                    LocalVideo video, int sectionCount,
                    String sectionLabel) {
            this.type = type;
            this.key = key;
            this.category = category;
            this.video = video;
            this.sectionCount = sectionCount;
            this.sectionLabel = sectionLabel;
        }

        static Row special(int type, String key) {
            return new Row(type, key, null, null, 0, "");
        }

        static Row category(CacheCategory category) {
            return new Row(TYPE_CATEGORY, "category:" + category.id,
                    category, null, 0, "");
        }

        static Row section(String key, int count, String label) {
            return new Row(TYPE_SECTION, key, null, null, count, label);
        }

        static Row video(LocalVideo video) {
            return new Row(TYPE_VIDEO, "video:" + video.cacheKey,
                    null, video, 0, "");
        }

        String contentSignature() {
            if (type == TYPE_CATEGORY)
                return category.name + "|" + category.videoCount + "|" + category.cover;
            if (type == TYPE_VIDEO)
                return video.title + "|" + video.size + "|" + video.progressLabel()
                        + "|" + video.cover;
            if (type == TYPE_SECTION) return String.valueOf(sectionCount);
            return key;
        }
    }
}
