package com.RobinNotBad.BiliClient.model;

import java.util.ArrayList;

public class LocalVideo {
    public String cacheKey;
    public String cover;
    public String title;
    public long categoryId;
    public String categoryName;
    public ArrayList<LocalEpisode> episodes = new ArrayList<>();
    public long size;

    public LocalVideo() {
    }

    public void calcTotalSize() {
        size = 0;
        for (LocalEpisode episode : episodes) size += episode.size;
    }

    public boolean isSingleEpisode() {
        return episodes.size() == 1;
    }

    public LocalEpisode firstEpisode() {
        return episodes.isEmpty() ? null : episodes.get(0);
    }

    public String progressLabel() {
        if (isSingleEpisode()) {
            LocalEpisode episode = firstEpisode();
            return episode == null ? "" : episode.progressLabel();
        }
        int completed = 0;
        for (LocalEpisode episode : episodes)
            if (episode.completed) completed++;
        if (completed > 0) return "已看完 " + completed + "/" + episodes.size();
        for (LocalEpisode episode : episodes) {
            String label = episode.progressLabel();
            if (!label.isEmpty()) return label;
        }
        return "";
    }
}
