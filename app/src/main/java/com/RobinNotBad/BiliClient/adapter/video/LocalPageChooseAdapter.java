package com.RobinNotBad.BiliClient.adapter.video;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.model.LocalEpisode;

import java.util.ArrayList;

public class LocalPageChooseAdapter
        extends RecyclerView.Adapter<LocalPageChooseAdapter.Holder> {
    private final Context context;
    private ArrayList<LocalEpisode> episodes = new ArrayList<>();
    private OnEpisodeClickListener clickListener;
    private OnEpisodeClickListener longClickListener;

    public LocalPageChooseAdapter(Context context) {
        this.context = context;
        setHasStableIds(true);
    }

    public void setOnItemClickListener(OnEpisodeClickListener listener) {
        clickListener = listener;
    }

    public void setOnItemLongClickListener(OnEpisodeClickListener listener) {
        longClickListener = listener;
    }

    public void submitList(ArrayList<LocalEpisode> newEpisodes) {
        ArrayList<LocalEpisode> oldEpisodes = episodes;
        DiffUtil.DiffResult diff = DiffUtil.calculateDiff(new DiffUtil.Callback() {
            @Override
            public int getOldListSize() {
                return oldEpisodes.size();
            }

            @Override
            public int getNewListSize() {
                return newEpisodes.size();
            }

            @Override
            public boolean areItemsTheSame(int oldPosition, int newPosition) {
                return oldEpisodes.get(oldPosition).episodeKey
                        .equals(newEpisodes.get(newPosition).episodeKey);
            }

            @Override
            public boolean areContentsTheSame(int oldPosition, int newPosition) {
                LocalEpisode oldEpisode = oldEpisodes.get(oldPosition);
                LocalEpisode newEpisode = newEpisodes.get(newPosition);
                return oldEpisode.title.equals(newEpisode.title)
                        && oldEpisode.progressLabel().equals(
                        newEpisode.progressLabel());
            }
        });
        episodes = newEpisodes;
        diff.dispatchUpdatesTo(this);
    }

    @Override
    public long getItemId(int position) {
        return episodes.get(position).episodeKey.hashCode();
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(context).inflate(
                R.layout.cell_choose, parent, false);
        return new Holder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        LocalEpisode episode = episodes.get(position);
        String progress = episode.progressLabel();
        holder.title.setText(progress.isEmpty()
                ? episode.title : episode.title + " · " + progress);
        holder.itemView.setOnClickListener(view -> {
            if (clickListener != null) clickListener.onEpisodeClick(episode);
        });
        holder.itemView.setOnLongClickListener(view -> {
            if (longClickListener == null) return false;
            longClickListener.onEpisodeClick(episode);
            return true;
        });
    }

    @Override
    public int getItemCount() {
        return episodes.size();
    }

    public interface OnEpisodeClickListener {
        void onEpisodeClick(LocalEpisode episode);
    }

    public static class Holder extends RecyclerView.ViewHolder {
        final TextView title;

        public Holder(@NonNull View itemView) {
            super(itemView);
            title = itemView.findViewById(R.id.text);
        }
    }
}
