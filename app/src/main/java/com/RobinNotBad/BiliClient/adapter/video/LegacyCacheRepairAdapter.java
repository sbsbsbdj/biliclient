package com.RobinNotBad.BiliClient.adapter.video;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListUpdateCallback;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.util.LegacyCacheRepairEngine;

import java.util.ArrayList;

public class LegacyCacheRepairAdapter
        extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
    private static final int TYPE_ACTION = 0;
    private static final int TYPE_ITEM = 1;

    private final Context context;
    private ArrayList<LegacyCacheRepairEngine.CacheGroup> items =
            new ArrayList<>();
    private ArrayList<Signature> signatures = new ArrayList<>();
    private boolean running;
    private int remainingCount;
    private OnActionListener actionListener;
    private OnItemListener itemListener;

    public LegacyCacheRepairAdapter(Context context) {
        this.context = context;
        setHasStableIds(true);
    }

    public void setOnActionListener(OnActionListener listener) {
        actionListener = listener;
    }

    public void setOnItemListener(OnItemListener listener) {
        itemListener = listener;
    }

    public void submit(ArrayList<LegacyCacheRepairEngine.CacheGroup> newItems,
                       boolean isRunning) {
        ArrayList<Signature> oldSignatures = signatures;
        ArrayList<Signature> newSignatures = new ArrayList<>();
        for (LegacyCacheRepairEngine.CacheGroup group : newItems)
            newSignatures.add(new Signature(group));
        DiffUtil.DiffResult diff = DiffUtil.calculateDiff(new DiffUtil.Callback() {
            @Override
            public int getOldListSize() {
                return oldSignatures.size();
            }

            @Override
            public int getNewListSize() {
                return newSignatures.size();
            }

            @Override
            public boolean areItemsTheSame(int oldPosition, int newPosition) {
                return oldSignatures.get(oldPosition).cacheKey.equals(
                        newSignatures.get(newPosition).cacheKey);
            }

            @Override
            public boolean areContentsTheSame(int oldPosition, int newPosition) {
                return oldSignatures.get(oldPosition).equals(
                        newSignatures.get(newPosition));
            }
        });
        int newRemaining = 0;
        for (LegacyCacheRepairEngine.CacheGroup group : newItems) {
            if (LegacyCacheRepairEngine.STATE_PENDING.equals(group.state)
                    || LegacyCacheRepairEngine.STATE_ERROR.equals(group.state))
                newRemaining++;
        }
        items = newItems;
        signatures = newSignatures;
        boolean headerChanged = running != isRunning
                || remainingCount != newRemaining;
        running = isRunning;
        remainingCount = newRemaining;
        diff.dispatchUpdatesTo(new ListUpdateCallback() {
            @Override
            public void onInserted(int position, int count) {
                notifyItemRangeInserted(position + 1, count);
            }

            @Override
            public void onRemoved(int position, int count) {
                notifyItemRangeRemoved(position + 1, count);
            }

            @Override
            public void onMoved(int fromPosition, int toPosition) {
                notifyItemMoved(fromPosition + 1, toPosition + 1);
            }

            @Override
            public void onChanged(int position, int count,
                                  Object payload) {
                notifyItemRangeChanged(position + 1, count, payload);
            }
        });
        if (headerChanged) notifyItemChanged(0);
    }

    @Override
    public int getItemViewType(int position) {
        return position == 0 ? TYPE_ACTION : TYPE_ITEM;
    }

    @Override
    public long getItemId(int position) {
        return position == 0 ? Long.MIN_VALUE
                : items.get(position - 1).cacheKey.hashCode();
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent,
                                                       int viewType) {
        if (viewType == TYPE_ACTION) {
            return new ActionHolder(LayoutInflater.from(context)
                    .inflate(R.layout.cell_goto, parent, false));
        }
        return new ItemHolder(LayoutInflater.from(context)
                .inflate(R.layout.cell_legacy_cache_item, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder,
                                 int position) {
        if (holder instanceof ActionHolder) {
            ActionHolder action = (ActionHolder) holder;
            if (running) action.title.setText("正在自动匹配，请稍候…");
            else if (remainingCount > 0)
                action.title.setText("开始自动匹配（剩余 " + remainingCount + "）");
            else action.title.setText("没有等待自动匹配的缓存");
            action.itemView.setOnClickListener(view -> {
                if (!running && actionListener != null)
                    actionListener.onStart();
            });
            return;
        }
        LegacyCacheRepairEngine.CacheGroup group = items.get(position - 1);
        ItemHolder item = (ItemHolder) holder;
        item.title.setText(group.title);
        item.extra.setText(statusText(group));
        item.itemView.setOnClickListener(view -> {
            if (!running
                    && !LegacyCacheRepairEngine.STATE_MATCHED.equals(group.state)
                    && itemListener != null)
                itemListener.onItemClick(group);
        });
    }

    private String statusText(LegacyCacheRepairEngine.CacheGroup group) {
        if (LegacyCacheRepairEngine.STATE_MATCHED.equals(group.state))
            return "已补全，可正常参与观看记录上报";
        if (LegacyCacheRepairEngine.STATE_SEARCHING.equals(group.state))
            return "正在补全 " + group.missingEpisodes + " 个分集";
        return "缺少 " + group.missingEpisodes + " 个分集 · "
                + group.message;
    }

    @Override
    public int getItemCount() {
        return items.size() + 1;
    }

    public interface OnActionListener {
        void onStart();
    }

    public interface OnItemListener {
        void onItemClick(LegacyCacheRepairEngine.CacheGroup group);
    }

    static class ActionHolder extends RecyclerView.ViewHolder {
        final TextView title;

        ActionHolder(@NonNull View itemView) {
            super(itemView);
            title = itemView.findViewById(R.id.text);
        }
    }

    static class ItemHolder extends RecyclerView.ViewHolder {
        final TextView title;
        final TextView extra;

        ItemHolder(@NonNull View itemView) {
            super(itemView);
            title = itemView.findViewById(R.id.text_title);
            extra = itemView.findViewById(R.id.text_extra);
        }
    }

    private static class Signature {
        final String cacheKey;
        final String title;
        final String state;
        final String message;
        final int missing;

        Signature(LegacyCacheRepairEngine.CacheGroup group) {
            cacheKey = group.cacheKey;
            title = group.title;
            state = group.state;
            message = group.message;
            missing = group.missingEpisodes;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof Signature)) return false;
            Signature value = (Signature) other;
            return missing == value.missing
                    && cacheKey.equals(value.cacheKey)
                    && title.equals(value.title)
                    && state.equals(value.state)
                    && message.equals(value.message);
        }
    }
}
