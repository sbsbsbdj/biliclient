package com.RobinNotBad.BiliClient.util;

import com.RobinNotBad.BiliClient.helper.sql.CacheCategoryStore;
import com.RobinNotBad.BiliClient.helper.sql.LocalPlaybackStore;
import com.RobinNotBad.BiliClient.model.CacheCategory;
import com.RobinNotBad.BiliClient.model.LocalCacheMetadata;
import com.RobinNotBad.BiliClient.model.LocalEpisode;
import com.RobinNotBad.BiliClient.model.LocalPlaybackProgress;
import com.RobinNotBad.BiliClient.model.LocalVideo;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

public final class LocalCacheScanner {
    private LocalCacheScanner() {
    }

    public static ArrayList<LocalVideo> scan() {
        File root = FileUtil.getVideoDownloadPath();
        File[] cacheDirectories = root.listFiles();
        if (cacheDirectories == null) return new ArrayList<>();
        Arrays.sort(cacheDirectories, (left, right) ->
                left.getName().compareToIgnoreCase(right.getName()));

        Map<String, Long> assignments = CacheCategoryStore.getAssignments();
        HashMap<Long, String> categoryNames = new HashMap<>();
        for (CacheCategory category : CacheCategoryStore.getCategories())
            categoryNames.put(category.id, category.name);
        Map<String, LocalPlaybackProgress> progressMap;
        try {
            progressMap = LocalPlaybackStore.getAllProgress();
        } catch (Exception ignored) {
            progressMap = new HashMap<>();
        }

        ArrayList<LocalVideo> videos = new ArrayList<>();
        for (File directory : cacheDirectories) {
            if (!directory.isDirectory()) continue;
            LocalVideo video = scanFolder(directory, progressMap);
            if (video == null) continue;
            Long categoryId = assignments.get(video.cacheKey);
            video.categoryId = categoryId == null
                    ? CacheCategoryStore.UNCLASSIFIED : categoryId;
            video.categoryName = video.categoryId == CacheCategoryStore.UNCLASSIFIED
                    ? CacheCategoryStore.UNCLASSIFIED_NAME
                    : categoryNames.get(video.categoryId);
            if (video.categoryName == null) {
                video.categoryId = CacheCategoryStore.UNCLASSIFIED;
                video.categoryName = CacheCategoryStore.UNCLASSIFIED_NAME;
            }
            videos.add(video);
        }
        return videos;
    }

    private static LocalVideo scanFolder(File directory,
                                         Map<String, LocalPlaybackProgress> progressMap) {
        LocalVideo localVideo = new LocalVideo();
        localVideo.cacheKey = directory.getName();
        localVideo.title = directory.getName();
        localVideo.cover = new File(directory, "cover.png").getPath();
        localVideo.episodes = new ArrayList<>();

        File directMedia = getMediaFile(directory);
        if (directMedia != null) {
            if (new File(directory, ".DOWNLOADING").exists()) return null;
            LocalCacheMetadata metadata = LocalCacheMetadata.read(directory);
            if (metadata != null && !metadata.title.isEmpty())
                localVideo.title = metadata.title;
            LocalEpisode episode = createEpisode(localVideo.cacheKey, directory,
                    "single", directMedia, new File(directory, "danmaku.xml"),
                    metadata, progressMap);
            localVideo.episodes.add(episode);
        } else {
            File[] pages = directory.listFiles();
            if (pages == null) return null;
            Arrays.sort(pages, (left, right) ->
                    left.getName().compareToIgnoreCase(right.getName()));
            for (File page : pages) {
                if (!page.isDirectory()) continue;
                if (new File(page, ".DOWNLOADING").exists()) continue;
                File pageMedia = getMediaFile(page);
                if (pageMedia == null) continue;
                LocalCacheMetadata metadata = LocalCacheMetadata.read(page);
                if (localVideo.episodes.isEmpty()
                        && metadata != null && !metadata.title.isEmpty())
                    localVideo.title = metadata.title;
                localVideo.episodes.add(createEpisode(localVideo.cacheKey, page,
                        page.getName(), pageMedia, new File(page, "danmaku.xml"),
                        metadata, progressMap));
            }
        }

        if (localVideo.episodes.isEmpty()) return null;
        localVideo.calcTotalSize();
        return localVideo;
    }

    private static LocalEpisode createEpisode(String cacheKey, File folder,
                                              String episodeKey, File media,
                                              File danmaku,
                                              LocalCacheMetadata metadata,
                                              Map<String, LocalPlaybackProgress> progressMap) {
        LocalEpisode episode = new LocalEpisode();
        episode.episodeKey = episodeKey;
        episode.mediaPath = media.getPath();
        episode.danmakuPath = danmaku.getPath();
        episode.size = media.length();
        episode.title = metadata != null && !metadata.partTitle.isEmpty()
                ? metadata.partTitle : folder.getName();
        if (metadata != null) {
            episode.aid = metadata.aid;
            episode.cid = metadata.cid;
        }
        LocalPlaybackProgress progress = progressMap.get(
                LocalPlaybackStore.progressKey(cacheKey, episode));
        if (progress != null) {
            episode.positionMs = progress.positionMs;
            episode.durationMs = progress.durationMs;
            episode.completed = progress.completed;
        }
        return episode;
    }

    private static File getMediaFile(File directory) {
        File video = new File(directory, "video.mp4");
        if (video.isFile() && video.length() > 0) return video;
        File audio = new File(directory, "audio.m4a");
        if (audio.isFile() && audio.length() > 0) return audio;
        return null;
    }
}
