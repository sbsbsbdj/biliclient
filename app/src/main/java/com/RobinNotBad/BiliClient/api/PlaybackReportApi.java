package com.RobinNotBad.BiliClient.api;

import com.RobinNotBad.BiliClient.model.LocalPlaybackEvent;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import okhttp3.Response;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;

public final class PlaybackReportApi {
    private static final String VIEW_URL =
            "https://api.bilibili.com/x/click-interface/click/web/h5";
    private static final String HEARTBEAT_URL =
            "https://api.bilibili.com/x/click-interface/web/heartbeat";

    private PlaybackReportApi() {
    }

    /**
     * 上报一次有效播放确认。网页播放器会在首次播放时调用这个接口，
     * 它负责观看计数、每日观看任务等统计，和 history/report 不是同一件事。
     */
    public static int reportView(LocalPlaybackEvent event)
            throws IOException, JSONException {
        String referUrl = videoUrl(event.aid);
        JSONObject extra = new JSONObject()
                .put("play_method", 0)
                .put("play_volume", 100)
                .put("auto_play", 0);
        NetWorkUtil.FormData data = new NetWorkUtil.FormData()
                .put("mid", event.accountMid)
                .put("aid", event.aid)
                .put("cid", event.cid)
                .put("part", emptyFallback(event.partTitle, "视频"))
                .put("lv", 0)
                .put("ftime", event.startTs)
                .put("stime", event.startTs)
                .put("type", 3)
                .put("sub_type", 0)
                .put("refer_url", referUrl)
                .put("bsource", "")
                .put("outer", 0)
                .put("statistics", "{}")
                .put("mobi_app", "web")
                .put("device", "web")
                .put("platform", "web")
                .put("cur_language", "")
                .put("perfer_type", "{}")
                .put("play_mode", 0)
                .put("extra", extra.toString())
                .put("csrf", SharedPreferencesUtil.getString(
                        SharedPreferencesUtil.csrf, ""));
        NetWorkUtil.FormData wbi = new NetWorkUtil.FormData()
                .put("w_aid", event.aid)
                .put("w_part", emptyFallback(event.partTitle, "视频"))
                .put("w_ftime", event.startTs)
                .put("w_stime", event.startTs)
                .put("w_type", 3);
        return postSigned(VIEW_URL, data, wbi);
    }

    /**
     * 按网页播放器的开始、间隔和结束三个阶段补发心跳。
     */
    public static int reportHeartbeats(LocalPlaybackEvent event)
            throws IOException, JSONException, InterruptedException {
        int code = sendHeartbeat(event, 1, 0, 0, 0);
        if (code != 0) return code;

        long realPlayedSec = Math.max(0, event.watchedMs / 1000L);
        long maxProgressSec = Math.max(event.positionSec,
                event.maxPlayProgressSec);
        if (realPlayedSec >= 15) {
            Thread.sleep(100);
            code = sendHeartbeat(event, 0, realPlayedSec,
                    event.positionSec, maxProgressSec);
            if (code != 0) return code;
        }

        Thread.sleep(100);
        long endedProgress = event.completed ? -1 : event.positionSec;
        return sendHeartbeat(event, 4, realPlayedSec,
                endedProgress, maxProgressSec);
    }

    private static int sendHeartbeat(LocalPlaybackEvent event, int playType,
                                     long realPlayedSec, long playedSec,
                                     long maxProgressSec)
            throws IOException, JSONException {
        String referUrl = videoUrl(event.aid);
        JSONObject extra = new JSONObject()
                .put("play_method", 0)
                .put("play_volume", 100)
                .put("auto_play", 0);
        NetWorkUtil.FormData data = new NetWorkUtil.FormData()
                .put("start_ts", event.startTs)
                .put("mid", event.accountMid)
                .put("aid", event.aid)
                .put("cid", event.cid)
                .put("type", 3)
                .put("sub_type", 0)
                .put("dt", 2)
                .put("play_type", playType)
                .put("realtime", realPlayedSec)
                .put("played_time", playedSec)
                .put("real_played_time", realPlayedSec)
                .put("refer_url", referUrl)
                .put("quality", 0)
                .put("is_auto_qn", 0)
                .put("video_duration", event.videoDurationSec)
                .put("last_play_progress_time",
                        Math.max(0, event.positionSec))
                .put("max_play_progress_time", maxProgressSec)
                .put("outer", 0)
                .put("mobi_app", "web")
                .put("device", "web")
                .put("platform", "web")
                .put("cur_language_vt", "{}")
                .put("perfer_type", "{}")
                .put("play_mode", 0)
                .put("extra", extra.toString())
                .put("csrf", SharedPreferencesUtil.getString(
                        SharedPreferencesUtil.csrf, ""));
        NetWorkUtil.FormData wbi = new NetWorkUtil.FormData()
                .put("w_start_ts", event.startTs)
                .put("w_mid", event.accountMid)
                .put("w_aid", event.aid)
                .put("w_dt", 2)
                .put("w_realtime", realPlayedSec)
                .put("w_played_time", playedSec)
                .put("w_real_played_time", realPlayedSec)
                .put("w_video_duration", event.videoDurationSec)
                .put("w_last_play_progress_time",
                        Math.max(0, event.positionSec))
                .put("w_max_play_progress_time", maxProgressSec);
        return postSigned(HEARTBEAT_URL, data, wbi);
    }

    private static int postSigned(String url, NetWorkUtil.FormData data,
                                  NetWorkUtil.FormData wbi)
            throws IOException, JSONException {
        String signedUrl = ConfInfoApi.signWBI(
                url + "?" + wbi.toString());
        Response response = NetWorkUtil.post(
                signedUrl, data.toString(), NetWorkUtil.webHeaders);
        if (response.body() == null) throw new IOException("空响应");
        JSONObject result = new JSONObject(response.body().string());
        return result.optInt("code", -1);
    }

    private static String videoUrl(long aid) {
        return "https://www.bilibili.com/video/av" + aid;
    }

    private static String emptyFallback(String value, String fallback) {
        return value == null || value.isEmpty() ? fallback : value;
    }
}
