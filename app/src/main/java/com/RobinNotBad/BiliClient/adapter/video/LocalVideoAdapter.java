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

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.video.local.LocalPageChooseActivity;
import com.RobinNotBad.BiliClient.api.PlayerApi;
import com.RobinNotBad.BiliClient.helper.sql.LocalPlaybackStore;
import com.RobinNotBad.BiliClient.model.CacheCategory;
import com.RobinNotBad.BiliClient.model.LocalEpisode;
import com.RobinNotBad.BiliClient.model.LocalVideo;
import com.RobinNotBad.BiliClient.model.PlayerData;
import com.RobinNotBad.BiliClient.util.GlideUtil;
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

public class LocalVideoAdapter extends RecyclerView.Adapter<LocalVideoAdapter.Holder> {
    private static final int TYPE_CREATE = 0;
    private static final int TYPE_DOWNLOAD = 1;
    private static final int TYPE_CATEGORY = 2;
    private static final int TYPE_SECTION = 3;
    private static final int TYPE_VIDEO = 4;
    private static final int TYPE_CREATE_SUB = 5;
    private static final long HOLD_TO_DRAG_MS = 320L;
    private static final long MENU_AFTER_HAPTIC_MS = 180L;

    private final Context context;
    private final boolean categoryDetail;
    private final Handler dragHandler = new Handler(Looper.getMainLooper());
    private final int dragTouchSlop;
    private final int dragActivationSlop;
    private ArrayList<Row> rows = new ArrayList<>();
    private OnPrimaryActionListener primaryActionListener;
    private OnCategoryActionListener categoryClickListener;
    private OnCategoryActionListener categoryLongClickListener;
    private OnVideoActionListener videoLongClickListener;
    private View.OnClickListener downloadClickListener;
    private OnDragStartListener dragStartListener;
    private OnCreateSubcategoryListener createSubcategoryListener;
    private long nestTargetId = -1;
    private RecyclerView recyclerView;

    public LocalVideoAdapter(Context context, boolean categoryDetail) {
        this.context = context;
        this.categoryDetail = categoryDetail;
        dragTouchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        dragActivationSlop = Math.max(4, dragTouchSlop / 2);
        setHasStableIds(true);
    }

    public void submitData(ArrayList<CacheCategory> categories,
                           ArrayList<LocalVideo> videos,
                           ArrayList<String> itemOrder) {
        ArrayList<Row> newRows = buildRows(categories, videos, itemOrder);
        ArrayList<Row> oldRows = rows;
        DiffUtil.DiffResult diff = DiffUtil.calculateDiff(new DiffUtil.Callback() {
            @Override
            public int getOldListSize() {
                return oldRows.size();
            }

            @Override
            public int getNewListSize() {
                return newRows.size();
            }

            @Override
            public boolean areItemsTheSame(int oldPosition, int newPosition) {
                return oldRows.get(oldPosition).key.equals(newRows.get(newPosition).key);
            }

            @Override
            public boolean areContentsTheSame(int oldPosition, int newPosition) {
                return oldRows.get(oldPosition).contentSignature()
                        .equals(newRows.get(newPosition).contentSignature());
            }
        });
        rows = newRows;
        diff.dispatchUpdatesTo(this);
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

    public void setNestTarget(long categoryId) {
        long old = nestTargetId;
        nestTargetId = categoryId;
        applyNestVisual(old, false);
        applyNestVisual(categoryId, true);
    }

    private void applyNestVisual(long categoryId, boolean nest) {
        if (categoryId <= 0) return;
        for (int i = 0; i < rows.size(); i++) {
            Row row = rows.get(i);
            if (row.type == TYPE_CATEGORY && row.category.id == categoryId) {
                if (recyclerView != null) {
                    RecyclerView.ViewHolder holder =
                            recyclerView.findViewHolderForAdapterPosition(i);
                    if (holder instanceof Holder)
                        bindNestVisual((Holder) holder, row.category, nest);
                }
                return;
            }
        }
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
        dragHandler.removeCallbacksAndMessages(null);
        this.recyclerView = null;
    }

    @Override
    public void onViewRecycled(@NonNull Holder holder) {
        if (holder.dragTouchListener instanceof DragTouchListener)
            ((DragTouchListener) holder.dragTouchListener).cancel();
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
        if (viewType == TYPE_CATEGORY || viewType == TYPE_VIDEO)
            holder.dragTouchListener = new DragTouchListener(holder);
        return holder;
    }

    @Override
    public void onBindViewHolder(@NonNull Holder item, int position) {
        Row row = rows.get(position);
        if (row.type == TYPE_CREATE) {
            item.itemView.setOnTouchListener(null);
            item.title.setText(categoryDetail ? "+ 添加视频" : "+ 创建分类");
            item.itemView.setOnClickListener(view -> {
                if (primaryActionListener != null) primaryActionListener.onPrimaryAction();
            });
            item.itemView.setOnLongClickListener(null);
        } else if (row.type == TYPE_CREATE_SUB) {
            item.itemView.setOnTouchListener(null);
            item.title.setText("+ 新建子分类");
            item.itemView.setOnClickListener(view -> {
                if (createSubcategoryListener != null)
                    createSubcategoryListener.onCreateSubcategory();
            });
            item.itemView.setOnLongClickListener(null);
        } else if (row.type == TYPE_DOWNLOAD) {
            item.itemView.setOnTouchListener(null);
            item.title.setText("下载任务");
            item.itemView.setOnClickListener(downloadClickListener);
            item.itemView.setOnLongClickListener(null);
        } else if (row.type == TYPE_CATEGORY) {
            CacheCategory category = row.category;
            bindNestVisual(item, category, category.id == nestTargetId);
            item.extra.setText(String.valueOf(category.videoCount));
            if (category.cover == null || category.cover.isEmpty())
                item.cover.setImageResource(R.mipmap.placeholder);
            else
                Glide.with(BiliTerminal.context).asDrawable().load(category.cover)
                        .transition(GlideUtil.getTransitionOptions())
                        .apply(RequestOptions.bitmapTransform(
                                new RoundedCorners(ToolsUtil.dp2px(5))))
                        .diskCacheStrategy(DiskCacheStrategy.RESOURCE)
                        .placeholder(R.mipmap.placeholder)
                        .into(item.cover);
            item.itemView.setOnClickListener(view -> {
                if (categoryClickListener != null)
                    categoryClickListener.onCategoryAction(category);
            });
            item.itemView.setOnTouchListener(item.dragTouchListener);
            item.itemView.setOnLongClickListener(null);
        } else if (row.type == TYPE_SECTION) {
            item.itemView.setOnTouchListener(null);
            item.title.setText(row.sectionLabel);
            item.itemView.setOnClickListener(null);
            item.itemView.setOnLongClickListener(null);
        } else {
            LocalVideo video = row.video;
            showVideo(item, video);
            item.itemView.setOnClickListener(view -> playVideo(video));
            item.itemView.setOnTouchListener(item.dragTouchListener);
            item.itemView.setOnLongClickListener(null);
        }
    }

    private void showVideo(Holder item, LocalVideo video) {
        item.title.setText(video.title);
        String size = String.format(Locale.CHINA, "%.2f",
                video.size / 1000000f) + "MB";
        String progress = video.progressLabel();
        item.extra.setText(progress.isEmpty() ? size : size + " · " + progress);
        Glide.with(BiliTerminal.context).asDrawable().load(video.cover)
                .transition(GlideUtil.getTransitionOptions())
                .apply(RequestOptions.bitmapTransform(
                        new RoundedCorners(ToolsUtil.dp2px(5))))
                .diskCacheStrategy(DiskCacheStrategy.RESOURCE)
                .placeholder(R.mipmap.placeholder)
                .into(item.cover);
    }

    private void playVideo(LocalVideo localVideo) {
        if (localVideo.episodes.isEmpty()) return;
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
        Row row = rows.remove(fromPosition);
        rows.add(toPosition, row);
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

    public static class Holder extends RecyclerView.ViewHolder {
        final TextView title;
        final TextView extra;
        final ImageView cover;
        View.OnTouchListener dragTouchListener;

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

    private final class DragTouchListener implements View.OnTouchListener {
        private final Holder holder;
        private float downX;
        private float downY;
        private boolean pressed;
        private boolean armed;
        private boolean dragging;
        private boolean menuShown;

        private final Runnable armRunnable;
        private final Runnable menuRunnable;

        DragTouchListener(Holder holder) {
            this.holder = holder;
            menuRunnable = () -> {
                if (!pressed || !armed || dragging || menuShown) return;
                menuShown = true;
                cancel();
                holder.itemView.cancelLongPress();
                holder.itemView.setPressed(false);
                notifyLongPress();
            };
            armRunnable = () -> {
                if (!pressed || dragging) return;
                armed = true;
                vibrateLongPress();
                ViewParent parent = holder.itemView.getParent();
                if (parent != null)
                    parent.requestDisallowInterceptTouchEvent(true);
                dragHandler.removeCallbacks(menuRunnable);
                dragHandler.postDelayed(menuRunnable, MENU_AFTER_HAPTIC_MS);
            };
        }

        private void vibrateLongPress() {
            if (holder.itemView.performHapticFeedback(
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

        void cancel() {
            pressed = false;
            armed = false;
            dragHandler.removeCallbacks(armRunnable);
            dragHandler.removeCallbacks(menuRunnable);
            ViewParent parent = holder.itemView.getParent();
            if (parent != null)
                parent.requestDisallowInterceptTouchEvent(false);
        }

        private void startDragNow() {
            if (dragging
                    || holder.getAdapterPosition() == RecyclerView.NO_POSITION) {
                cancel();
                return;
            }
            cancel();
            dragging = true;
            holder.itemView.cancelLongPress();
            if (dragStartListener != null)
                dragStartListener.onDragStart(holder);
        }

        private void notifyLongPress() {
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
                    cancel();
                    dragging = false;
                    menuShown = false;
                    downX = event.getX();
                    downY = event.getY();
                    pressed = true;
                    dragHandler.postDelayed(armRunnable, HOLD_TO_DRAG_MS);
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (menuShown) {
                        handled = true;
                        break;
                    }
                    if (!pressed || dragging) break;
                    float dx = event.getX() - downX;
                    float dy = event.getY() - downY;
                    float distanceSquared = dx * dx + dy * dy;
                    if (!armed) {
                        if (distanceSquared
                                > dragTouchSlop * dragTouchSlop)
                            cancel();
                    } else if (distanceSquared
                            > dragActivationSlop * dragActivationSlop) {
                        startDragNow();
                        handled = true;
                    }
                    break;
                case MotionEvent.ACTION_UP:
                    boolean alreadyShown = menuShown;
                    boolean longPress = pressed && armed
                            && !dragging && !menuShown;
                    cancel();
                    dragging = false;
                    menuShown = false;
                    if (longPress) {
                        view.cancelLongPress();
                        view.setPressed(false);
                        notifyLongPress();
                        handled = true;
                    } else if (alreadyShown) {
                        handled = true;
                    }
                    break;
                case MotionEvent.ACTION_CANCEL:
                    cancel();
                    dragging = false;
                    menuShown = false;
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
