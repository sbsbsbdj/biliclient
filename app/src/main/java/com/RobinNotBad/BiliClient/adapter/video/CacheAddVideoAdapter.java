package com.RobinNotBad.BiliClient.adapter.video;

import android.annotation.SuppressLint;
import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.model.LocalVideo;
import com.RobinNotBad.BiliClient.util.GlideUtil;
import com.RobinNotBad.BiliClient.util.ToolsUtil;
import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.load.resource.bitmap.RoundedCorners;
import com.bumptech.glide.request.RequestOptions;

import java.util.ArrayList;
import java.util.Locale;

public class CacheAddVideoAdapter extends RecyclerView.Adapter<CacheAddVideoAdapter.Holder> {
    private final Context context;
    private ArrayList<LocalVideo> videos = new ArrayList<>();
    private final OnVideoClickListener clickListener;

    public CacheAddVideoAdapter(Context context,
                                OnVideoClickListener clickListener) {
        this.context = context;
        this.clickListener = clickListener;
        setHasStableIds(true);
    }

    public void submitList(ArrayList<LocalVideo> newVideos) {
        ArrayList<LocalVideo> oldVideos = videos;
        DiffUtil.DiffResult diff = DiffUtil.calculateDiff(new DiffUtil.Callback() {
            @Override
            public int getOldListSize() {
                return oldVideos.size();
            }

            @Override
            public int getNewListSize() {
                return newVideos.size();
            }

            @Override
            public boolean areItemsTheSame(int oldPosition, int newPosition) {
                return oldVideos.get(oldPosition).cacheKey
                        .equals(newVideos.get(newPosition).cacheKey);
            }

            @Override
            public boolean areContentsTheSame(int oldPosition, int newPosition) {
                LocalVideo oldVideo = oldVideos.get(oldPosition);
                LocalVideo newVideo = newVideos.get(newPosition);
                return oldVideo.title.equals(newVideo.title)
                        && oldVideo.size == newVideo.size
                        && oldVideo.cover.equals(newVideo.cover);
            }
        });
        videos = newVideos;
        diff.dispatchUpdatesTo(this);
    }

    @Override
    public long getItemId(int position) {
        return videos.get(position).cacheKey.hashCode();
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new Holder(LayoutInflater.from(context)
                .inflate(R.layout.cell_video_local, parent, false));
    }

    @SuppressLint("SetTextI18n")
    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        LocalVideo video = videos.get(position);
        holder.title.setText(video.title);
        holder.extra.setText(String.format(Locale.CHINA, "%.2f MB",
                video.size / 1000000f));
        Glide.with(context).asDrawable().load(video.cover)
                .transition(GlideUtil.getTransitionOptions())
                .apply(RequestOptions.bitmapTransform(
                        new RoundedCorners(ToolsUtil.dp2px(5))))
                .diskCacheStrategy(DiskCacheStrategy.RESOURCE)
                .placeholder(R.mipmap.placeholder)
                .into(holder.cover);
        holder.itemView.setOnClickListener(view ->
                clickListener.onVideoClick(video));
    }

    @Override
    public int getItemCount() {
        return videos.size();
    }

    public interface OnVideoClickListener {
        void onVideoClick(LocalVideo video);
    }

    static class Holder extends RecyclerView.ViewHolder {
        final TextView title;
        final TextView extra;
        final ImageView cover;

        Holder(@NonNull View itemView) {
            super(itemView);
            title = itemView.findViewById(R.id.text_title);
            extra = itemView.findViewById(R.id.text_extra);
            cover = itemView.findViewById(R.id.img_cover);
        }
    }
}
