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
import java.util.concurrent.atomic.AtomicLong;

public final class LocalCacheScanner {
    private static final Object FILE_LOCK = new Object();
    private static final AtomicLong FILE_REVISION = new AtomicLong();
    private static final AtomicLong METADATA_REVISION = new AtomicLong();
    private static ArrayList<LocalVideo> fileSnapshot;
    private static long fileSnapshotRevision = -1L;

    private LocalCacheScanner() {
    }

    /**
     * A complete view of cache files and the SQLite metadata needed by the
     * cache page. LocalVideo/LocalEpisode instances in the result are copies
     * and can safely be handed to the UI thread.
     */
    public static final class Snapshot {
        public final ArrayList<LocalVideo> videos;
        public final ArrayList<CacheCategory> categories;
        public final Map<Long, Map<String, Integer>> videoOrders;
        public final long fileRevision;
        public final long metadataRevision;

        Snapshot(ArrayList<LocalVideo> videos,
                 ArrayList<CacheCategory> categories,
                 Map<Long, Map<String, Integer>> videoOrders,
                 long fileRevision,
                 long metadataRevision) {
            this.videos = videos;
            this.categories = categories;
            this.videoOrders = videoOrders;
            this.fileRevision = fileRevision;
            this.metadataRevision = metadataRevision;
        }

        public boolean isCurrent() {
            return fileRevision == FILE_REVISION.get()
                    && metadataRevision == METADATA_REVISION.get();
        }
    }

    /**
     * Used by callers that only need videos, such as the "add cached video"
     * picker. It shares the file snapshot with the main cache page.
     */
    public static ArrayList<LocalVideo> scan() {
        return loadSnapshot(false).videos;
    }

    /**
     * Loads the file snapshot and batch-loads all SQLite metadata. Directory
     * enumeration only happens on a cold start or after invalidateFiles() or
     * a manual pull-to-refresh. If metadata changes while this method is
     * reading it, Snapshot.isCurrent() returns false so the caller can retry.
     */
    public static Snapshot loadSnapshot(boolean forceFiles) {
        long fileRevision = FILE_REVISION.get();
        long metadataRevision = METADATA_REVISION.get();
        ArrayList<LocalVideo> files = loadFileSnapshot(forceFiles, fileRevision);
        ArrayList<CacheCategory> categories = CacheCategoryStore.getCategories();
        Map<String, Long> assignments = CacheCategoryStore.getAssignments();
        Map<Long, Map<String, Integer>> videoOrders =
                CacheCategoryStore.getVideoOrders();
        Map<String, LocalPlaybackProgress> progressMap;
        try {
            progressMap = LocalPlaybackStore.getAllProgress();
        } catch (Exception ignored) {
            progressMap = new HashMap<>();
        }
        return new Snapshot(
                applyMetadata(files, categories, assignments, progressMap),
                categories, videoOrders, fileRevision, metadataRevision);
    }

    /** Marks the directory snapshot stale after cache files are added/removed. */
    public static void invalidateFiles() {
        FILE_REVISION.incrementAndGet();
    }

    /** Marks classification/order data stale after a category mutation. */
    public static void invalidateMetadata() {
        METADATA_REVISION.incrementAndGet();
    }

    /** Marks every cache snapshot stale after a compound cache mutation. */
    public static void invalidateAll() {
        FILE_REVISION.incrementAndGet();
        METADATA_REVISION.incrementAndGet();
    }

    public static long getFileRevision() {
        return FILE_REVISION.get();
    }

    public static long getMetadataRevision() {
        return METADATA_REVISION.get();
    }

    private static ArrayList<LocalVideo> loadFileSnapshot(
            boolean force, long requestedRevision) {
        synchronized (FILE_LOCK) {
            if (!force && fileSnapshot != null
                    && fileSnapshotRevision == requestedRevision)
                return fileSnapshot;
            ArrayList<LocalVideo> scanned = scanFilesInternal();
            if (FILE_REVISION.get() == requestedRevision) {
                fileSnapshot = scanned;
                fileSnapshotRevision = requestedRevision;
            } else {
                // A download/delete happened during the scan. Do not mark the
                // stale result clean; the caller sees the revision mismatch
                // and retries through the normal single-flight path.
                fileSnapshot = null;
                fileSnapshotRevision = -1L;
            }
            return scanned;
        }
    }

    /**
     * Only touches cache files. Kept public for callers that intentionally
     * need a raw scan; normal page refreshes use loadSnapshot().
     */
    public static ArrayList<LocalVideo> scanFiles() {
        return scanFilesInternal();
    }

    private static ArrayList<LocalVideo> scanFilesInternal() {
        File root = FileUtil.getVideoDownloadPath();
        File[] cacheDirectories = root.listFiles();
        if (cacheDirectories == null) return new ArrayList<>();
        Arrays.sort(cacheDirectories, (left, right) ->
                left.getName().compareToIgnoreCase(right.getName()));

        ArrayList<LocalVideo> videos = new ArrayList<>();
        for (File directory : cacheDirectories) {
            if (!directory.isDirectory()) continue;
            LocalVideo video = scanFolder(directory);
            if (video != null) videos.add(video);
        }
        return videos;
    }

    public static ArrayList<LocalVideo> applyMetadata(
            ArrayList<LocalVideo> fileVideos,
            ArrayList<CacheCategory> categories,
            Map<String, Long> assignments,
            Map<String, LocalPlaybackProgress> progressMap) {
        HashMap<Long, String> categoryNames = new HashMap<>();
        for (CacheCategory category : categories)
            categoryNames.put(category.id, category.name);

        ArrayList<LocalVideo> result = new ArrayList<>(fileVideos.size());
        for (LocalVideo source : fileVideos) {
            LocalVideo video = copyVideo(source);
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
            applyProgress(video, progressMap);
            result.add(video);
        }
        return result;
    }

    /** Applies progress rows keyed by progressKey to a video copy. */
    public static void applyProgress(LocalVideo video,
                                     Map<String, LocalPlaybackProgress> progressMap) {
        if (video == null || progressMap == null) return;
        for (LocalEpisode episode : video.episodes) {
            LocalPlaybackProgress progress = progressMap.get(
                    LocalPlaybackStore.progressKey(video.cacheKey, episode));
            if (progress == null) continue;
            episode.positionMs = progress.positionMs;
            episode.durationMs = progress.durationMs;
            episode.completed = progress.completed;
        }
    }

    /** Applies per-episode rows returned by getProgressForCache() to a copy. */
    public static void applyEpisodeProgress(LocalVideo video,
                                            Map<String, LocalPlaybackProgress> progressByEpisode) {
        if (video == null || progressByEpisode == null) return;
        for (LocalEpisode episode : video.episodes) {
            LocalPlaybackProgress progress = progressByEpisode.get(episode.episodeKey);
            if (progress == null) continue;
            episode.positionMs = progress.positionMs;
            episode.durationMs = progress.durationMs;
            episode.completed = progress.completed;
        }
    }

    private static LocalVideo scanFolder(File directory) {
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
                    metadata);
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
                        metadata));
            }
        }

        if (localVideo.episodes.isEmpty()) return null;
        localVideo.calcTotalSize();
        return localVideo;
    }

    private static LocalEpisode createEpisode(String cacheKey, File folder,
                                              String episodeKey, File media,
                                              File danmaku,
                                              LocalCacheMetadata metadata) {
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
        return episode;
    }

    private static LocalVideo copyVideo(LocalVideo source) {
        LocalVideo video = new LocalVideo();
        video.cacheKey = source.cacheKey;
        video.cover = source.cover;
        video.title = source.title;
        video.categoryId = source.categoryId;
        video.categoryName = source.categoryName;
        video.size = source.size;
        video.episodes = new ArrayList<>(source.episodes.size());
        for (LocalEpisode sourceEpisode : source.episodes) {
            LocalEpisode episode = new LocalEpisode();
            episode.episodeKey = sourceEpisode.episodeKey;
            episode.title = sourceEpisode.title;
            episode.mediaPath = sourceEpisode.mediaPath;
            episode.danmakuPath = sourceEpisode.danmakuPath;
            episode.aid = sourceEpisode.aid;
            episode.cid = sourceEpisode.cid;
            episode.size = sourceEpisode.size;
            episode.positionMs = sourceEpisode.positionMs;
            episode.durationMs = sourceEpisode.durationMs;
            episode.completed = sourceEpisode.completed;
            video.episodes.add(episode);
        }
        return video;
    }

    private static File getMediaFile(File directory) {
        File video = new File(directory, "video.mp4");
        if (video.isFile() && video.length() > 0) return video;
        File audio = new File(directory, "audio.m4a");
        if (audio.isFile() && audio.length() > 0) return audio;
        return null;
    }
}
