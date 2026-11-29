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
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.video.local.LocalPageChooseActivity;
import com.RobinNotBad.BiliClient.api.PlayerApi;
import com.RobinNotBad.BiliClient.listener.OnItemLongClickListener;
import com.RobinNotBad.BiliClient.model.CacheCategory;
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

public class LocalVideoAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
    private static final int TYPE_CREATE = 0;
    private static final int TYPE_DOWNLOAD = 1;
    private static final int TYPE_CATEGORY = 2;
    private static final int TYPE_SECTION = 3;
    private static final int TYPE_VIDEO = 4;

    private final Context context;
    private final ArrayList<CacheCategory> categories;
    private final ArrayList<LocalVideo> videos;
    private final boolean categoryDetail;
    private OnCreateClickListener createClickListener;
    private OnItemClickListener categoryClickListener;
    private OnItemLongClickListener categoryLongClickListener;
    private OnItemLongClickListener videoLongClickListener;
    private View.OnClickListener downloadClickListener;

    public LocalVideoAdapter(Context context, ArrayList<CacheCategory> categories,
                             ArrayList<LocalVideo> videos, boolean categoryDetail) {
        this.context = context;
        this.categories = categories;
        this.videos = videos;
        this.categoryDetail = categoryDetail;
    }

    public void setOnCreateClickListener(OnCreateClickListener listener) {
        createClickListener = listener;
    }

    public void setOnCategoryClickListener(OnItemClickListener listener) {
        categoryClickListener = listener;
    }

    public void setOnCategoryLongClickListener(OnItemLongClickListener listener) {
        categoryLongClickListener = listener;
    }

    public void setOnVideoLongClickListener(OnItemLongClickListener listener) {
        videoLongClickListener = listener;
    }

    public void setOnDownloadClickListener(View.OnClickListener listener) {
        downloadClickListener = listener;
    }

    @Override
    public int getItemViewType(int position) {
        if (categoryDetail) return position == 0 ? TYPE_CREATE : TYPE_VIDEO;
        if (position == 0) return TYPE_CREATE;
        if (position == 1) return TYPE_DOWNLOAD;
        if (position <= categories.size() + 1) return TYPE_CATEGORY;
        if (position == categories.size() + 2) return TYPE_SECTION;
        return TYPE_VIDEO;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        int layout;
        if (viewType == TYPE_CREATE) layout = R.layout.cell_create_folder_button;
        else if (viewType == TYPE_DOWNLOAD) layout = R.layout.cell_goto;
        else if (viewType == TYPE_CATEGORY) layout = R.layout.cell_cache_category;
        else if (viewType == TYPE_SECTION) layout = R.layout.cell_cache_section_header;
        else layout = R.layout.cell_video_local;
        return new Holder(LayoutInflater.from(context).inflate(layout, parent, false), viewType);
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        Holder item = (Holder) holder;
        int type = getItemViewType(position);
        if (type == TYPE_CREATE) {
            item.title.setText(categoryDetail ? "+ 添加视频" : "+ 创建分类");
            item.itemView.setOnClickListener(view -> {
                if (createClickListener != null) createClickListener.onCreateClick();
            });
            item.itemView.setOnLongClickListener(null);
            return;
        }

        if (type == TYPE_DOWNLOAD) {
            item.title.setText("下载任务");
            item.itemView.setOnClickListener(downloadClickListener);
            item.itemView.setOnLongClickListener(null);
            return;
        }

        if (type == TYPE_CATEGORY) {
            int index = position - 2;
            CacheCategory category = categories.get(index);
            item.title.setText(category.name);
            item.extra.setText(String.valueOf(category.videoCount));
            if (category.cover == null || category.cover.isEmpty()) {
                item.cover.setImageResource(R.mipmap.placeholder);
            } else {
                Glide.with(BiliTerminal.context).asDrawable().load(category.cover)
                        .transition(GlideUtil.getTransitionOptions())
                        .apply(RequestOptions.bitmapTransform(
                                new RoundedCorners(ToolsUtil.dp2px(5))))
                        .diskCacheStrategy(DiskCacheStrategy.NONE)
                        .placeholder(R.mipmap.placeholder)
                        .into(item.cover);
            }
            item.itemView.setOnClickListener(view -> {
                if (categoryClickListener != null)
                    categoryClickListener.onItemClick(index);
            });
            item.itemView.setOnLongClickListener(view -> {
                if (categoryLongClickListener == null) return false;
                categoryLongClickListener.onItemLongClick(index);
                return true;
            });
            return;
        }

        if (type == TYPE_SECTION) {
            item.title.setText(CacheCategoryName.UNCLASSIFIED
                    + "（" + videos.size() + "）");
            item.itemView.setOnClickListener(null);
            item.itemView.setOnLongClickListener(null);
            return;
        }

        int videoIndex = categoryDetail
                ? position - 1 : position - categories.size() - 3;
        if (videoIndex < 0 || videoIndex >= videos.size()) return;
        LocalVideo video = videos.get(videoIndex);
        showVideo(item, video);
        item.itemView.setOnClickListener(view -> playVideo(video));
        item.itemView.setOnLongClickListener(view -> {
            if (videoLongClickListener == null) return false;
            videoLongClickListener.onItemLongClick(videoIndex);
            return true;
        });
    }

    private void showVideo(Holder item, LocalVideo video) {
        item.title.setText(video.title);
        String size = String.format(Locale.CHINA, "%.2f",
                video.size / 1000000f) + "MB";
        item.extra.setText(categoryDetail ? size : size);
        Glide.with(BiliTerminal.context).asDrawable().load(video.cover)
                .transition(GlideUtil.getTransitionOptions())
                .apply(RequestOptions.bitmapTransform(
                        new RoundedCorners(ToolsUtil.dp2px(5))))
                .diskCacheStrategy(DiskCacheStrategy.NONE)
                .placeholder(R.mipmap.placeholder)
                .into(item.cover);
    }

    private void playVideo(LocalVideo localVideo) {
        if (localVideo.videoFileList == null || localVideo.videoFileList.isEmpty()) return;
        if (localVideo.videoFileList.size() == 1) {
            PlayerData playerData = new PlayerData(PlayerData.TYPE_LOCAL);
            String mediaPath = localVideo.videoFileList.get(0);
            playerData.videoUrl = mediaPath;
            if (localVideo.danmakuFileList != null
                    && !localVideo.danmakuFileList.isEmpty())
                playerData.danmakuUrl = localVideo.danmakuFileList.get(0);
            playerData.title = localVideo.title;
            try {
                Intent player = PlayerApi.jumpToPlayer(playerData);
                if (mediaPath.endsWith("audio.m4a"))
                    player.putExtra("audio_only", true);
                context.startActivity(player);
            } catch (ActivityNotFoundException e) {
                MsgUtil.showMsg("跳转失败");
            }
        } else {
            Intent intent = new Intent(context, LocalPageChooseActivity.class)
                    .putExtra("pageList", localVideo.pageList)
                    .putExtra("videoFileList", localVideo.videoFileList)
                    .putExtra("danmakuFileList", localVideo.danmakuFileList)
                    .putExtra("title", localVideo.title);
            context.startActivity(intent);
        }
    }

    @Override
    public int getItemCount() {
        if (categoryDetail) return videos.size() + 1;
        return categories.size() + videos.size() + 3;
    }

    public interface OnCreateClickListener {
        void onCreateClick();
    }

    public interface OnItemClickListener {
        void onItemClick(int position);
    }

    private static class Holder extends RecyclerView.ViewHolder {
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
            } else if (viewType == TYPE_CREATE || viewType == TYPE_DOWNLOAD) {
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

    private static class CacheCategoryName {
        static final String UNCLASSIFIED = "未分类";
    }
}
