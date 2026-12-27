package com.RobinNotBad.BiliClient.util;

import android.media.MediaMetadataRetriever;
import android.util.Pair;

import com.RobinNotBad.BiliClient.api.SearchApi;
import com.RobinNotBad.BiliClient.helper.sql.LocalPlaybackStore;
import com.RobinNotBad.BiliClient.model.LocalCacheMetadata;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;

public final class LegacyCacheRepairEngine {
    public static final String STATE_PENDING = "pending";
    public static final String STATE_SEARCHING = "searching";
    public static final String STATE_MATCHED = "matched";
    public static final String STATE_UNRESOLVED = "unresolved";
    public static final String STATE_ERROR = "error";

    private LegacyCacheRepairEngine() {
    }

    public static class CacheEpisode {
        public File folder;
        public String episodeKey;
        public File media;
        public boolean audioOnly;
        public String partTitle;
        public long aid;
        public long cid;
        public long durationMs;
    }

    public static class CacheGroup {
        public String cacheKey;
        public String title;
        public File directory;
        public boolean multiPage;
        public int totalEpisodes;
        public int missingEpisodes;
        public long localDurationMs;
        public String state = STATE_PENDING;
        public String message = "等待匹配";
        public ArrayList<CacheEpisode> episodes = new ArrayList<>();
        public ArrayList<Candidate> candidates = new ArrayList<>();
    }

    public static class Candidate {
        public long aid;
        public String bvid = "";
        public String title = "";
        public String upName = "";
        public long durationSec;

        public String displayText() {
            String duration = durationSec > 0 ? " · " + formatDuration(durationSec) : "";
            return title + "\n" + upName + duration;
        }
    }

    public static class VideoPage {
        public long cid;
        public String title = "";
        public long durationSec;
    }

    public static class VideoDetail {
        public long aid;
        public String title = "";
        public long durationSec;
        public ArrayList<VideoPage> pages = new ArrayList<>();
    }

    public static ArrayList<CacheGroup> scan() {
        ArrayList<CacheGroup> result = new ArrayList<>();
        File root = FileUtil.getVideoDownloadPath();
        File[] directories = root.listFiles();
        if (directories == null) return result;
        Arrays.sort(directories, (left, right) ->
                left.getName().compareToIgnoreCase(right.getName()));
        for (File directory : directories) {
            if (!directory.isDirectory()) continue;
            CacheGroup group = scanGroup(directory);
            if (group != null && group.missingEpisodes > 0)
                result.add(group);
        }
        return result;
    }

    private static CacheGroup scanGroup(File directory) {
        File direct = getMediaFile(directory);
        CacheGroup group = new CacheGroup();
        group.cacheKey = directory.getName();
        group.directory = directory;
        group.title = directory.getName();

        if (direct != null) {
            if (new File(directory, ".DOWNLOADING").exists()) return null;
            CacheEpisode episode = scanEpisode(group, directory, "single",
                    direct, false);
            group.episodes.add(episode);
        } else {
            File[] pages = directory.listFiles();
            if (pages == null) return null;
            Arrays.sort(pages, (left, right) ->
                    left.getName().compareToIgnoreCase(right.getName()));
            for (File page : pages) {
                if (!page.isDirectory()) continue;
                if (new File(page, ".DOWNLOADING").exists()) continue;
                File media = getMediaFile(page);
                if (media == null) continue;
                group.episodes.add(scanEpisode(group, page, page.getName(),
                        media, true));
            }
            group.multiPage = group.episodes.size() > 1;
        }

        if (group.episodes.isEmpty()) return null;
        group.totalEpisodes = group.episodes.size();
        for (CacheEpisode episode : group.episodes) {
            group.localDurationMs += episode.durationMs;
            if (episode.aid <= 0 || episode.cid <= 0)
                group.missingEpisodes++;
        }
        return group;
    }

    private static CacheEpisode scanEpisode(CacheGroup group, File folder,
                                            String episodeKey, File media,
                                            boolean multi) {
        CacheEpisode episode = new CacheEpisode();
        episode.folder = folder;
        episode.episodeKey = episodeKey;
        episode.media = media;
        episode.audioOnly = media.getName().endsWith(".m4a");
        episode.partTitle = folder.getName();
        episode.durationMs = readDuration(media);
        LocalCacheMetadata metadata = LocalCacheMetadata.read(folder);
        if (metadata != null) {
            if (!metadata.title.isEmpty()) group.title = metadata.title;
            if (!metadata.partTitle.isEmpty())
                episode.partTitle = metadata.partTitle;
            episode.aid = metadata.aid;
            episode.cid = metadata.cid;
        } else if (!multi) {
            group.title = group.cacheKey;
        }
        return episode;
    }

    public static boolean repair(CacheGroup group) {
        group.state = STATE_SEARCHING;
        group.message = "正在匹配";
        try {
            VideoDetail knownDetail = null;
            long knownAid = findKnownAid(group);
            if (knownAid > 0) {
                knownDetail = fetchDetail(knownAid);
                if (knownDetail == null)
                    throw new IOException("无法读取已知视频详情");
            }

            if (knownDetail == null) {
                loadCandidates(group);
                if (group.candidates.isEmpty()) {
                    markUnresolved(group, "未找到候选视频，请点击手动确认");
                    return false;
                }
                ArrayList<Candidate> exact = new ArrayList<>();
                for (Candidate candidate : group.candidates) {
                    if (titlesEquivalent(group.title, candidate.title))
                        exact.add(candidate);
                }
                if (exact.isEmpty()) {
                    markUnresolved(group,
                            "标题不完全匹配（" + group.candidates.size()
                                    + " 个候选），请点击手动确认");
                    return false;
                }
                if (exact.size() == 1) {
                    knownDetail = fetchDetail(exact.get(0).aid);
                    if (knownDetail == null)
                        throw new IOException("无法读取匹配视频详情");
                    if (!durationMatches(group, knownDetail)) {
                        markUnresolved(group,
                                "同名视频时长不一致，请点击手动确认");
                        return false;
                    }
                } else {
                    ArrayList<VideoDetail> durationMatches = new ArrayList<>();
                    int checked = 0;
                    for (Candidate candidate : exact) {
                        if (checked++ >= 6) break;
                        VideoDetail detail = fetchDetail(candidate.aid);
                        if (detail != null && durationMatches(group, detail))
                            durationMatches.add(detail);
                        Thread.sleep(350);
                    }
                    if (durationMatches.size() != 1) {
                        markUnresolved(group,
                                "存在多个同名视频，请点击手动确认");
                        return false;
                    }
                    knownDetail = durationMatches.get(0);
                }
            }

            int repaired = applyDetail(group, knownDetail, false);
            if (repaired <= 0) {
                markUnresolved(group,
                        "找到视频，但分集名称无法一一对应，请检查缓存");
                return false;
            }
            if (group.missingEpisodes > 0) {
                markUnresolved(group,
                        "已补全 " + repaired + " 个分集，仍缺少 "
                                + group.missingEpisodes + " 个");
                return false;
            }
            group.state = STATE_MATCHED;
            group.message = "已补全";
            return true;
        } catch (IOException e) {
            group.state = STATE_ERROR;
            group.message = "网络异常，稍后重试";
            return false;
        } catch (Exception e) {
            group.state = STATE_ERROR;
            group.message = "匹配失败：" + readableError(e);
            return false;
        }
    }

    public static void loadCandidates(CacheGroup group) throws Exception {
        if (!group.candidates.isEmpty()) return;
        SearchApi.search_keyword = "";
        SearchApi.seid = "";
        Object raw = SearchApi.searchType(group.title, 1, "video");
        if (!(raw instanceof JSONArray)) return;
        JSONArray array = (JSONArray) raw;
        for (int i = 0; i < array.length() && group.candidates.size() < 10; i++) {
            JSONObject card = array.optJSONObject(i);
            if (card == null) continue;
            if (!card.optString("type").isEmpty()
                    && !"video".equals(card.optString("type")))
                continue;
            long aid = card.optLong("aid", card.optLong("id", 0));
            if (aid <= 0) continue;
            Candidate candidate = new Candidate();
            candidate.aid = aid;
            candidate.bvid = card.optString("bvid", "");
            candidate.title = cleanTitle(card.optString("title", ""));
            candidate.upName = card.optString("author", "");
            candidate.durationSec = parseDuration(card.optString("duration", ""));
            group.candidates.add(candidate);
        }
        Collections.sort(group.candidates, (left, right) -> {
            boolean l = titlesEquivalent(group.title, left.title);
            boolean r = titlesEquivalent(group.title, right.title);
            if (l != r) return l ? -1 : 1;
            return 0;
        });
    }

    public static boolean applyManual(CacheGroup group, Candidate candidate) {
        group.state = STATE_SEARCHING;
        group.message = "正在补全";
        try {
            VideoDetail detail = fetchDetail(candidate.aid);
            if (detail == null) throw new IOException("视频详情为空");
            int repaired = applyDetail(group, detail, true);
            if (repaired <= 0) {
                markUnresolved(group, "该视频的分集无法与缓存对应");
                return false;
            }
            if (group.missingEpisodes > 0) {
                markUnresolved(group,
                        "已补全 " + repaired + " 个分集，仍缺少 "
                                + group.missingEpisodes + " 个");
                return false;
            }
            group.state = STATE_MATCHED;
            group.message = "已补全";
            return true;
        } catch (IOException e) {
            group.state = STATE_ERROR;
            group.message = "网络异常，稍后重试";
            return false;
        } catch (Exception e) {
            group.state = STATE_ERROR;
            group.message = "补全失败：" + readableError(e);
            return false;
        }
    }

    private static int applyDetail(CacheGroup group, VideoDetail detail,
                                   boolean manual) {
        ArrayList<Pair<CacheEpisode, VideoPage>> mappings =
                mapEpisodes(group, detail, manual);
        int repaired = 0;
        for (Pair<CacheEpisode, VideoPage> mapping : mappings) {
            CacheEpisode episode = mapping.first;
            VideoPage page = mapping.second;
            try {
                LocalCacheMetadata metadata = new LocalCacheMetadata();
                metadata.aid = detail.aid;
                metadata.cid = page.cid;
                metadata.title = detail.title;
                metadata.partTitle = group.multiPage
                        ? page.title : detail.title;
                metadata.downloadType = episode.audioOnly
                        ? "audio_only" : "video";
                metadata.write(episode.folder);
                episode.aid = detail.aid;
                episode.cid = page.cid;
                LocalPlaybackStore.migrateLegacyProgress(
                        group.cacheKey, episode.episodeKey,
                        detail.aid, page.cid);
                group.missingEpisodes = Math.max(0,
                        group.missingEpisodes - 1);
                repaired++;
            } catch (Exception ignored) {
            }
        }
        return repaired;
    }

    private static ArrayList<Pair<CacheEpisode, VideoPage>> mapEpisodes(
            CacheGroup group, VideoDetail detail, boolean manual) {
        ArrayList<Pair<CacheEpisode, VideoPage>> result = new ArrayList<>();
        ArrayList<CacheEpisode> missing = new ArrayList<>();
        for (CacheEpisode episode : group.episodes) {
            if (episode.aid <= 0 || episode.cid <= 0) missing.add(episode);
        }
        for (CacheEpisode episode : missing) {
            ArrayList<VideoPage> matches = new ArrayList<>();
            for (VideoPage page : detail.pages) {
                if (partsEquivalent(episode.partTitle, page.title)
                        || partsEquivalent(episode.episodeKey, page.title))
                    matches.add(page);
            }
            if (matches.size() == 1) {
                result.add(new Pair<>(episode, matches.get(0)));
                continue;
            }
            if (!group.multiPage) {
                if (detail.pages.size() == 1) {
                    result.add(new Pair<>(episode, detail.pages.get(0)));
                } else if (!detail.pages.isEmpty()
                        && durationClose(episode.durationMs,
                        detail.pages.get(0).durationSec * 1000L)) {
                    result.add(new Pair<>(episode, detail.pages.get(0)));
                }
            }
        }
        return result;
    }

    private static VideoDetail fetchDetail(long aid) throws Exception {
        JSONObject result = NetWorkUtil.getJson(
                "https://api.bilibili.com/x/web-interface/view?aid=" + aid);
        if (result.optInt("code", -1) != 0
                || !result.has("data") || result.isNull("data"))
            return null;
        JSONObject data = result.getJSONObject("data");
        VideoDetail detail = new VideoDetail();
        detail.aid = data.optLong("aid", aid);
        detail.title = data.optString("title", "");
        detail.durationSec = data.optLong("duration", 0);
        JSONArray pages = data.optJSONArray("pages");
        if (pages != null) {
            for (int i = 0; i < pages.length(); i++) {
                JSONObject page = pages.getJSONObject(i);
                VideoPage videoPage = new VideoPage();
                videoPage.cid = page.optLong("cid", 0);
                videoPage.title = page.optString("part", "");
                videoPage.durationSec = page.optLong("duration", 0);
                if (videoPage.cid > 0)
                    detail.pages.add(videoPage);
            }
        }
        return detail;
    }

    private static long findKnownAid(CacheGroup group) {
        for (CacheEpisode episode : group.episodes) {
            if (episode.aid > 0) return episode.aid;
        }
        return 0;
    }

    private static boolean durationMatches(CacheGroup group,
                                           VideoDetail detail) {
        long localMs = group.localDurationMs;
        if (localMs <= 0) return true;
        if (group.multiPage || detail.pages.size() <= 1)
            return durationClose(localMs, detail.durationSec * 1000L);
        for (VideoPage page : detail.pages) {
            if (durationClose(localMs, page.durationSec * 1000L))
                return true;
        }
        return false;
    }

    private static boolean durationClose(long localMs, long remoteMs) {
        if (localMs <= 0 || remoteMs <= 0) return true;
        long difference = Math.abs(localMs - remoteMs);
        long tolerance = Math.max(5000L, remoteMs / 50L);
        return difference <= tolerance;
    }

    private static boolean titlesEquivalent(String local, String remote) {
        if (local == null || remote == null) return false;
        if (local.equals(FileUtil.stringToFile(remote))) return true;
        String left = normalize(local);
        String right = normalize(remote);
        if (left.isEmpty() || right.isEmpty()) return false;
        if (left.equals(right)) return true;
        return local.length() >= 50 && right.startsWith(left);
    }

    private static boolean partsEquivalent(String local, String remote) {
        if (titlesEquivalent(local, remote)) return true;
        String left = normalize(local);
        String right = normalize(remote);
        return !left.isEmpty() && (left.equals(right)
                || (local.length() >= 40 && right.startsWith(left)));
    }

    private static String normalize(String value) {
        if (value == null) return "";
        String normalized = Normalizer.normalize(value, Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT);
        return normalized.replaceAll("[\\s\\p{P}\\p{S}]+", "");
    }

    private static String cleanTitle(String title) {
        if (title == null) return "";
        String cleaned = title
                .replace("<em class=\"keyword\">", "")
                .replace("</em>", "");
        return StringUtil.htmlToString(cleaned);
    }

    private static long parseDuration(String duration) {
        if (duration == null || duration.isEmpty()) return 0;
        String[] parts = duration.split(":");
        long total = 0;
        try {
            for (String part : parts)
                total = total * 60 + Long.parseLong(part);
        } catch (NumberFormatException ignored) {
            return 0;
        }
        return total;
    }

    private static long readDuration(File media) {
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(media.getAbsolutePath());
            String value = retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (value == null) return 0;
            return Long.parseLong(value);
        } catch (Exception ignored) {
            return 0;
        } finally {
            try {
                retriever.release();
            } catch (Exception ignored) {
            }
        }
    }

    private static File getMediaFile(File directory) {
        File video = new File(directory, "video.mp4");
        if (video.isFile() && video.length() > 0) return video;
        File audio = new File(directory, "audio.m4a");
        if (audio.isFile() && audio.length() > 0) return audio;
        return null;
    }

    private static void markUnresolved(CacheGroup group, String message) {
        group.state = STATE_UNRESOLVED;
        group.message = message;
    }

    private static String readableError(Exception error) {
        String message = error.getMessage();
        if (message == null || message.isEmpty())
            return error.getClass().getSimpleName();
        return message.length() > 60 ? message.substring(0, 60) : message;
    }

    private static String formatDuration(long seconds) {
        long minutes = seconds / 60;
        long rest = seconds % 60;
        return String.format(Locale.CHINA, "%02d:%02d", minutes, rest);
    }
}
