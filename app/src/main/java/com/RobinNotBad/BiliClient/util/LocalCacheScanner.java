package com.RobinNotBad.BiliClient.util;

import com.RobinNotBad.BiliClient.helper.sql.CacheCategoryStore;
import com.RobinNotBad.BiliClient.model.LocalVideo;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Map;

public final class LocalCacheScanner {
    private LocalCacheScanner() {
    }

    public static ArrayList<LocalVideo> scan() {
        File root = FileUtil.getVideoDownloadPath();
        File[] folders = root.listFiles();
        if (folders == null) return new ArrayList<>();
        Arrays.sort(folders, (left, right) ->
                left.getName().compareToIgnoreCase(right.getName()));

        Map<String, Long> assignments = CacheCategoryStore.getAssignments();
        Map<Long, String> categoryNames = new java.util.HashMap<>();
        for (com.RobinNotBad.BiliClient.model.CacheCategory category :
                CacheCategoryStore.getCategories())
            categoryNames.put(category.id, category.name);

        ArrayList<LocalVideo> videos = new ArrayList<>();
        for (File directory : folders) {
            if (!directory.isDirectory()) continue;
            LocalVideo video = scanFolder(directory);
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

    private static LocalVideo scanFolder(File directory) {
        LocalVideo localVideo = new LocalVideo();
        localVideo.cacheKey = directory.getName();
        localVideo.title = directory.getName();
        localVideo.cover = new File(directory, "cover.png").getPath();
        localVideo.pageList = new ArrayList<>();
        localVideo.danmakuFileList = new ArrayList<>();
        localVideo.videoFileList = new ArrayList<>();
        localVideo.sizeList = new ArrayList<>();

        File directMedia = getMediaFile(directory);
        File downloadingMark = new File(directory, ".DOWNLOADING");
        if (directMedia != null) {
            if (downloadingMark.exists()) return null;
            localVideo.sizeList.add(directMedia.length());
            localVideo.videoFileList.add(directMedia.getPath());
            localVideo.danmakuFileList.add(new File(directory, "danmaku.xml").getPath());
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
                localVideo.pageList.add(page.getName());
                localVideo.sizeList.add(pageMedia.length());
                localVideo.videoFileList.add(pageMedia.getPath());
                localVideo.danmakuFileList.add(new File(page, "danmaku.xml").getPath());
            }
        }

        if (localVideo.videoFileList.isEmpty()) return null;
        localVideo.calcTotalSize();
        return localVideo;
    }

    private static File getMediaFile(File directory) {
        File video = new File(directory, "video.mp4");
        if (video.isFile() && video.length() > 0) return video;
        File audio = new File(directory, "audio.m4a");
        if (audio.isFile() && audio.length() > 0) return audio;
        return null;
    }
}
