package com.RobinNotBad.BiliClient.api;

import com.RobinNotBad.BiliClient.model.ApiResult;
import com.RobinNotBad.BiliClient.model.LocalPlaybackEvent;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.StringUtil;

import okhttp3.Response;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.List;

public class HistoryApi {

    /**
     * 上传历史记录
     *
     * @param aid      视频aid
     * @param cid      分集cid
     * @param progress 观看进度，单位为s
     * @throws IOException
     */
    public static int reportHistory(long aid, long cid, long progress)
            throws IOException, JSONException {
        NetWorkUtil.FormData data = new NetWorkUtil.FormData()
                .put("aid", aid)
                .put("cid", cid)
                .put("progress", progress < 0 ? -1 : progress)
                .put("type", 3)
                .put("platform", "pc")
                .put("csrf", SharedPreferencesUtil.getString(
                        SharedPreferencesUtil.csrf, ""));
        return postHistory(data);
    }

    /**
     * 上报一次完整的本地观看会话。
     * 播放完成后必须传 progress=-1，否则到达视频末尾的记录会被服务端归零。
     */
    public static int reportHistory(LocalPlaybackEvent event)
            throws IOException, JSONException {
        NetWorkUtil.FormData data = new NetWorkUtil.FormData()
                .put("aid", event.aid)
                .put("cid", event.cid)
                .put("progress", event.completed ? -1 : event.positionSec)
                .put("type", 3)
                .put("duration", event.videoDurationSec)
                .put("start_ts", event.startTs)
                .put("device_ts", System.currentTimeMillis() / 1000L)
                .put("source", "player-old")
                .put("scene", "front")
                .put("platform", "pc")
                .put("csrf", SharedPreferencesUtil.getString(
                        SharedPreferencesUtil.csrf, ""));
        return postHistory(data);
    }

    private static int postHistory(NetWorkUtil.FormData data)
            throws IOException, JSONException {
        String url = "https://api.bilibili.com/x/v2/history/report";
        Response response = NetWorkUtil.post(
                url, data.toString(), NetWorkUtil.webHeaders);
        if (response.body() == null) throw new IOException("空响应");
        JSONObject result = new JSONObject(response.body().string());
        return result.optInt("code", -1);
    }

    /**
     * 获取视频历史记录
     *
     * @param lastResult 上一次获取返回的ApiResult，如果是第一次就传入新对象
     * @param videoList  已有的视频列表
     * @return 新的ApiResult，包含了返回码、文本信息以及翻页所需的offset
     * @throws IOException
     * @throws JSONException
     */
    public static ApiResult getHistory(ApiResult lastResult, List<VideoCard> videoList) throws IOException, JSONException {
        String url = "https://api.bilibili.com/x/web-interface/history/cursor?type=archive&view_at=" + lastResult.timestamp + "&business=" + lastResult.business + "&max=" + lastResult.offset;
        JSONObject result = NetWorkUtil.getJson(url);
        ApiResult apiResult = new ApiResult(result);
        if (!result.isNull("data")) {
            JSONObject data = result.getJSONObject("data");
            JSONArray list = data.getJSONArray("list");
            for (int i = 0; i < list.length(); i++) {
                JSONObject videoCard = list.getJSONObject(i);
                String title = videoCard.getString("title");
                String cover = videoCard.getString("cover");
                String upName = videoCard.getString("author_name");
                int progress = videoCard.getInt("progress");

                JSONObject history = videoCard.getJSONObject("history");
                long aid = history.getLong("oid");
                String bvid = history.getString("bvid");

                String viewStr;
                if (progress == 0) viewStr = "还没看过";
                else viewStr = "看到" + StringUtil.toTime(videoCard.getInt("progress"));

                videoList.add(new VideoCard(title, upName, viewStr, cover, aid, bvid));
            }
            if (list.length() == 0) apiResult.isBottom = true;

            JSONObject cursor = data.getJSONObject("cursor");
            apiResult.business = cursor.optString("business");
            apiResult.offset = cursor.optLong("max");
            apiResult.timestamp = cursor.optLong("view_at");
        }
        return apiResult;
    }

}
