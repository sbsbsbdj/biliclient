package com.RobinNotBad.BiliClient.adapter.video;

import android.annotation.SuppressLint;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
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

import java.util.ArrayList;
import java.util.Locale;
import java.util.Objects;

public class LocalVideoAdapter extends RecyclerView.Adapter<LocalVideoAdapter.Holder> {
    private static final int TYPE_CREATE = 0;
    private static final int TYPE_DOWNLOAD = 1;
    private static final int TYPE_CATEGORY = 2;
    private static final int TYPE_SECTION = 3;
    private static final int TYPE_VIDEO = 4;
    private static final int TYPE_CREATE_SUB = 5;

    private final Context context;
    private final boolean categoryDetail;
    private ArrayList<Row> rows = new ArrayList<>();
    private OnPrimaryActionListener primaryActionListener;
    private OnCategoryActionListener categoryClickListener;
    private OnCategoryActionListener categoryLongClickListener;
    private OnVideoActionListener videoLongClickListener;
    private View.OnClickListener downloadClickListener;
    private OnDragStartListener dragStartListener;
    private OnCreateSubcategoryListener createSubcategoryListener;
    private long nestTargetId = -1;

    public LocalVideoAdapter(Context context, boolean categoryDetail) {
        this.context = context;
        this.categoryDetail = categoryDetail;
        setHasStableIds(true);
    }

    public void submitData(ArrayList<CacheCategory> categories,
                           ArrayList<LocalVideo> videos) {
        ArrayList<Row> newRows = buildRows(categories, videos);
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
        notifyCategoryChanged(old);
        notifyCategoryChanged(categoryId);
    }

    private void notifyCategoryChanged(long categoryId) {
        if (categoryId <= 0) return;
        for (int i = 0; i < rows.size(); i++) {
            Row row = rows.get(i);
            if (row.type == TYPE_CATEGORY && row.category.id == categoryId) {
                notifyItemChanged(i);
                return;
            }
        }
    }

    private ArrayList<Row> buildRows(ArrayList<CacheCategory> categories,
                                     ArrayList<LocalVideo> videos) {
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
            for (CacheCategory category : categories)
                result.add(Row.category(category));
            result.add(Row.section("section:category-videos", videos.size(),
                    "分类内视频（" + videos.size() + "）"));
        }
        for (LocalVideo video : videos) result.add(Row.video(video));
        return result;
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
        return new Holder(LayoutInflater.from(context).inflate(layout, parent, false), viewType);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder item, int position) {
        Row row = rows.get(position);
        if (row.type == TYPE_CREATE) {
            item.title.setText(categoryDetail ? "+ 添加视频" : "+ 创建分类");
            item.itemView.setOnClickListener(view -> {
                if (primaryActionListener != null) primaryActionListener.onPrimaryAction();
            });
            item.itemView.setOnLongClickListener(null);
        } else if (row.type == TYPE_CREATE_SUB) {
            item.title.setText("+ 新建子分类");
            item.itemView.setOnClickListener(view -> {
                if (createSubcategoryListener != null)
                    createSubcategoryListener.onCreateSubcategory();
            });
            item.itemView.setOnLongClickListener(null);
        } else if (row.type == TYPE_DOWNLOAD) {
            item.title.setText("下载任务");
            item.itemView.setOnClickListener(downloadClickListener);
            item.itemView.setOnLongClickListener(null);
        } else if (row.type == TYPE_CATEGORY) {
            CacheCategory category = row.category;
            boolean nestTarget = category.id == nestTargetId;
            item.title.setText(nestTarget
                    ? "松手放入：" + category.name : category.name);
            item.itemView.setAlpha(nestTarget ? 0.7f : 1f);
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
            item.itemView.setOnLongClickListener(view -> {
                if (dragStartListener != null) {
                    dragStartListener.onDragStart(item);
                    return true;
                }
                if (categoryLongClickListener == null) return false;
                categoryLongClickListener.onCategoryAction(category);
                return true;
            });
        } else if (row.type == TYPE_SECTION) {
            item.title.setText(row.sectionLabel);
            item.itemView.setOnClickListener(null);
            item.itemView.setOnLongClickListener(null);
        } else {
            LocalVideo video = row.video;
            showVideo(item, video);
            item.itemView.setOnClickListener(view -> playVideo(video));
            item.itemView.setOnLongClickListener(view -> {
                if (dragStartListener != null) {
                    dragStartListener.onDragStart(item);
                    return true;
                }
                if (videoLongClickListener == null) return false;
                videoLongClickListener.onVideoAction(video);
                return true;
            });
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
