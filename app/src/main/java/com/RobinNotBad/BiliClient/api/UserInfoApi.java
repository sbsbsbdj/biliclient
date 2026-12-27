package com.RobinNotBad.BiliClient.api;

import com.RobinNotBad.BiliClient.model.ArticleCard;
import com.RobinNotBad.BiliClient.model.LiveRoom;
import com.RobinNotBad.BiliClient.model.UserInfo;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.util.DmImgParamUtil;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.StringUtil;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.List;
import java.util.Objects;

//用户信息API

public class UserInfoApi {

    public static UserInfo getUserInfo(long mid) throws IOException, JSONException {
        String url = "https://api.bilibili.com/x/web-interface/card?mid=" + mid;
        JSONObject all;
        try {
            all = getJsonWithRetry(url);
        } catch (Exception cardError) {
            return getUserInfoFromSpace(mid, cardError);
        }
        if (all.optInt("code", 0) != 0 || !all.has("data")
                || all.isNull("data")) {
            return getUserInfoFromSpace(mid, null);
        }
        if (all.has("data") && !all.isNull("data")) {
            try {
            String notice = "";
            try {
                JSONObject noticeAll = NetWorkUtil.getJson(
                        "https://api.bilibili.com/x/space/notice?mid=" + mid);
                if (noticeAll.optInt("code", 0) == 0
                        && noticeAll.has("data")
                        && !noticeAll.isNull("data"))
                    notice = noticeAll.optString("data", "");
            } catch (Exception ignored) {
                // 公告只是补充信息，失败时不能影响整个个人主页。
            }
            JSONObject data = all.getJSONObject("data");
            boolean followed = data.getBoolean("following");
            int fans = data.getInt("follower");

            JSONObject card = data.getJSONObject("card");
            String name = card.getString("name");
            String avatar = card.getString("face");
            String sign = card.getString("sign");
            JSONObject levelInfo = card.getJSONObject("level_info");
            int level = levelInfo.getInt("current_level");
            int attention = card.getInt("attention");

            JSONObject official_data = card.getJSONObject("Official");
            int official = official_data.getInt("role");
            String officialDesc = official_data.getString("title");

            String sys_notice = "";
            LiveRoom liveroom = null;
            boolean is_follow_display = false;

            JSONObject vip = card.getJSONObject("vip");
            if (vip.getInt("status") == 1) {
                UserInfo result = new UserInfo(mid, name, avatar, sign, fans, attention, level, followed, notice, official, officialDesc, vip.getInt("role"), sys_notice, liveroom, card.getInt("is_senior_member"));
                result.vip_nickname_color = vip.optString("nickname_color", "");
                result.is_follow_display = is_follow_display;
                return result;
            } else {
                UserInfo result = new UserInfo(mid, name, avatar, sign, fans, attention, level, followed, notice, official, officialDesc, sys_notice, liveroom, card.getInt("is_senior_member"));
                result.is_follow_display = is_follow_display;
                return result;
            }
            } catch (Exception parseError) {
                return getUserInfoFromSpace(mid, parseError);
            }
        } else return null;
    }

    private static UserInfo getUserInfoFromSpace(long mid,
                                                 Exception cardError)
            throws IOException, JSONException {
        try {
            String url = "https://api.bilibili.com/x/space/wbi/acc/info?mid=" + mid;
            JSONObject all = getWbiOrFallback(
                    DmImgParamUtil.getDmImgParamsUrl(url),
                    "https://api.bilibili.com/x/space/acc/info?mid=" + mid);
            JSONObject data = all.optJSONObject("data");
            if (data == null)
                throw new JSONException(all.optString("message", "用户信息加载失败"));

            int fans = 0;
            int following = 0;
            boolean followed = false;
            try {
                JSONObject stat = getJsonWithRetry(
                        "https://api.bilibili.com/x/relation/stat?vmid=" + mid);
                JSONObject statData = stat.optJSONObject("data");
                if (statData != null) {
                    fans = statData.optInt("follower", 0);
                    following = statData.optInt("following", 0);
                }
            } catch (Exception ignored) {
            }
            try {
                JSONObject relation = getJsonWithRetry(
                        "https://api.bilibili.com/x/relation?fid=" + mid);
                JSONObject relationData = relation.optJSONObject("data");
                if (relationData != null) {
                    int attribute = relationData.optInt("attribute", 0);
                    followed = attribute == 2 || attribute == 6;
                }
            } catch (Exception ignored) {
            }

            JSONObject official = data.optJSONObject("official");
            int officialRole = official == null ? 0 : official.optInt("role", 0);
            String officialDesc = official == null ? "" :
                    official.optString("title",
                            official.optString("desc", ""));
            JSONObject vip = data.optJSONObject("vip");
            int vipRole = vip == null ? 0 :
                    vip.optInt("role", vip.optInt("type", 0));
            String vipColor = vip == null ? "" :
                    vip.optString("nickname_color", "");

            String sysNotice = "";
            JSONObject sysNoticeObj = data.optJSONObject("sys_notice");
            if (sysNoticeObj != null) {
                sysNotice = sysNoticeObj.optString("content", "");
                sysNotice = sysNotice.replace("请点此查看纪念账号相关说明", "");
            }
            LiveRoom liveroom = null;
            JSONObject liveRoomJson = data.optJSONObject("live_room");
            if (liveRoomJson != null
                    && liveRoomJson.optInt("roomStatus", 0) == 1
                    && liveRoomJson.optInt("liveStatus", 0) == 1) {
                liveroom = new LiveRoom();
                liveroom.title = "直播中：" + liveRoomJson.optString("title", "");
                liveroom.user_cover = liveRoomJson.optString("cover", "");
                liveroom.roomid = liveRoomJson.optLong("roomid", 0);
            }
            JSONObject contract = data.optJSONObject("contract");
            boolean isFollowDisplay = contract != null
                    && contract.optBoolean("is_follow_display", false);

            UserInfo result = new UserInfo(
                    data.optLong("mid", mid),
                    data.optString("name", ""),
                    data.optString("face", ""),
                    data.optString("sign", ""),
                    fans, following, data.optInt("level", 0),
                    followed, "", officialRole, officialDesc,
                    vipRole, sysNotice, liveroom,
                    data.optInt("is_senior_member", 0));
            result.vip_nickname_color = vipColor;
            result.is_follow_display = isFollowDisplay;
            return result;
        } catch (Exception fallbackError) {
            if (cardError instanceof IOException)
                throw (IOException) cardError;
            if (cardError instanceof JSONException)
                throw (JSONException) cardError;
            if (fallbackError instanceof IOException)
                throw (IOException) fallbackError;
            if (fallbackError instanceof JSONException)
                throw (JSONException) fallbackError;
            throw new JSONException(fallbackError.getMessage());
        }
    }

    public static JSONObject getUserSpaceInfo(long mid) throws JSONException, IOException {
        String url = "https://api.bilibili.com/x/space/wbi/acc/info?";
        url += "mid=" + mid;
        JSONObject all = getWbiOrFallback(
                DmImgParamUtil.getDmImgParamsUrl(url),
                "https://api.bilibili.com/x/space/acc/info?mid=" + mid);
        if (all.has("data") && !all.isNull("data")) {
            return all.getJSONObject("data");
        }
        return null;
    }

    public static boolean fillUserSpaceExtras(UserInfo userInfo) {
        if (userInfo == null || userInfo.mid <= 0) return false;
        try {
            JSONObject data = getUserSpaceInfo(userInfo.mid);
            if (data == null) return false;
            boolean changed = false;
            JSONObject sysNoticeObj = data.optJSONObject("sys_notice");
            if (sysNoticeObj != null) {
                String value = sysNoticeObj.optString("content", "")
                        .replace("请点此查看纪念账号相关说明", "");
                if (!value.equals(userInfo.sys_notice)) {
                    userInfo.sys_notice = value;
                    changed = true;
                }
            }
            JSONObject liveRoomJson = data.optJSONObject("live_room");
            if (liveRoomJson != null
                    && liveRoomJson.optInt("roomStatus", 0) == 1
                    && liveRoomJson.optInt("liveStatus", 0) == 1) {
                LiveRoom room = new LiveRoom();
                room.title = "直播中：" + liveRoomJson.optString("title", "");
                room.user_cover = liveRoomJson.optString("cover", "");
                room.roomid = liveRoomJson.optLong("roomid", 0);
                userInfo.live_room = room;
                changed = true;
            }
            JSONObject contract = data.optJSONObject("contract");
            if (contract != null) {
                boolean value = contract.optBoolean("is_follow_display", false);
                if (value != userInfo.is_follow_display) {
                    userInfo.is_follow_display = value;
                    changed = true;
                }
            }
            return changed;
        } catch (Exception ignored) {
            return false;
        }
    }

    public static UserInfo getCurrentUserInfo() throws IOException, JSONException {
        try {
            JSONObject nav = getJsonWithRetry(
                    "https://api.bilibili.com/x/web-interface/nav");
            JSONObject data = nav.optJSONObject("data");
            if (nav.optInt("code", 0) == 0 && data != null
                    && data.optBoolean("isLogin", false)) {
                long mid = data.optLong("mid", 0);
                int fans = 0;
                try {
                    JSONObject stat = getJsonWithRetry(
                            "https://api.bilibili.com/x/relation/stat?vmid=" + mid);
                    JSONObject statData = stat.optJSONObject("data");
                    if (statData != null)
                        fans = statData.optInt("follower", 0);
                } catch (Exception ignored) {
                }
                JSONObject levelInfo = data.optJSONObject("level_info");
                JSONObject official = data.optJSONObject("official");
                int officialRole = official == null ? 0 : official.optInt("role", 0);
                String officialDesc = official == null ? "" :
                        official.optString("title",
                                official.optString("desc", ""));
                return new UserInfo(
                        mid, data.optString("uname", ""),
                        data.optString("face", ""),
                        data.optString("sign", ""),
                        fans, 0,
                        levelInfo == null ? 0 : levelInfo.optInt("current_level", 0),
                        false, "", officialRole, officialDesc,
                        levelInfo == null ? 0 : levelInfo.optLong("current_exp", 0),
                        levelInfo == null ? 0 : levelInfo.optLong("next_exp", 0),
                        data.optInt("is_senior_member", 0));
            }
        } catch (Exception ignored) {
            // 回退到旧的空间信息接口。
        }
        String url = "https://api.bilibili.com/x/space/myinfo";
        JSONObject all = getJsonWithRetry(url);
        if (all.has("data") && !all.isNull("data")) {
            JSONObject data = all.getJSONObject("data");
            long mid = data.getLong("mid");
            String name = data.getString("name");
            String avatar = data.getString("face");
            String sign = data.getString("sign");
            int fans = data.getInt("follower");
            int level = data.getInt("level");

            JSONObject official_data = data.getJSONObject("official");
            int official = official_data.getInt("role");
            String officialDesc = official_data.getString("desc");

            JSONObject level_exp = data.getJSONObject("level_exp");
            long current_exp = level_exp.getLong("current_exp");
            long next_exp = level_exp.getLong("next_exp");

            return new UserInfo(mid, name, avatar, sign, fans, 0, level, false, "", official, officialDesc, current_exp, next_exp, data.getInt("is_senior_member"));
        } else return new UserInfo(0, "加载失败", "", "", 0, 0, 0, false, "", 0, "", 0);
    }

    public static int getCurrentUserCoin() {
        try {
            String url = "https://account.bilibili.com/site/getCoin";
            JSONObject all = NetWorkUtil.getJson(url);
            if (all.has("data") && !all.isNull("data")) {
                JSONObject data = all.getJSONObject("data");
                return data.has("money") ? data.getInt("money") : 0;
            }
        } catch (IOException e) {
            e.printStackTrace();
        } catch (JSONException e) {
            e.printStackTrace();
        }
        return 0;
    }


    public static int getUserVideos(long mid, int page, String searchKeyword, List<VideoCard> videoList) throws IOException, JSONException {
        String query = "keyword=" + searchKeyword + "&mid=" + mid
                + "&order_avoided=true&order=pubdate&pn=" + page
                + "&ps=40&tid=0&web_location=333.999";
        String wbiUrl = "https://api.bilibili.com/x/space/wbi/arc/search?"
                + query;
        String fallbackUrl = "https://api.bilibili.com/x/space/arc/search?"
                + query;
        JSONObject all = getWbiOrFallback(
                DmImgParamUtil.getDmImgParamsUrl(wbiUrl), fallbackUrl);
        if (all.has("data") && !all.isNull("data")) {
            JSONObject data = all.getJSONObject("data");
            JSONObject list = data.getJSONObject("list");
            if (list.has("vlist") && !list.isNull("vlist")) {
                JSONArray vlist = list.getJSONArray("vlist");
                if (vlist.length() == 0) return 1;
                for (int i = 0; i < vlist.length(); i++) {
                    JSONObject card = vlist.getJSONObject(i);
                    String cover = card.getString("pic");
                    long play = card.getLong("play");
                    String playStr = StringUtil.toWan(play) + "观看";
                    long aid = card.getLong("aid");
                    String bvid = card.getString("bvid");
                    String upName = card.getString("author");
                    String title = card.getString("title");

                    videoList.add(new VideoCard(title, upName, playStr, cover, aid, bvid));
                }
                return 0;
            } else return -1;
        } else return -1;
    }


    public static int getUserArticles(long mid, int page, List<ArticleCard> articleList) throws IOException, JSONException {
        String query = "mid=" + mid + "&order_avoided=true&order=pubdate&pn=" + page
                + "&ps=30&tid=0";
        String wbiUrl = "https://api.bilibili.com/x/space/wbi/article?"
                + query;
        String fallbackUrl = "https://api.bilibili.com/x/space/article?"
                + query;
        JSONObject all = getWbiOrFallback(wbiUrl, fallbackUrl);
        if (all.has("data") && !all.isNull("data")) {
            JSONObject data = all.getJSONObject("data");
            if (data.has("articles")) {
                JSONArray list = data.getJSONArray("articles");
                if (list.length() == 0) return 1;
                for (int i = 0; i < list.length(); i++) {
                    JSONObject card = list.getJSONObject(i);

                    ArticleCard articleCard = new ArticleCard();
                    articleCard.id = card.getLong("id");
                    articleCard.title = card.getString("title");
                    JSONObject stats = card.getJSONObject("stats");
                    articleCard.view = StringUtil.toWan(stats.getInt("view")) + "阅读";
                    articleCard.cover = card.getString("banner_url");
                    JSONObject author = card.getJSONObject("author");
                    articleCard.upName = author.getString("name");
                    articleList.add(articleCard);
                }
                return 0;
            } else return 1;
        } else return -1;
    }

    private static JSONObject getJsonWithRetry(String url)
            throws IOException, JSONException {
        IOException ioError = null;
        JSONException jsonError = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                return NetWorkUtil.getJson(url);
            } catch (IOException e) {
                ioError = e;
            } catch (JSONException e) {
                jsonError = e;
            }
            if (attempt == 0) {
                try {
                    Thread.sleep(350);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        if (ioError != null) throw ioError;
        if (jsonError != null) throw jsonError;
        throw new IOException("请求失败");
    }

    private static JSONObject getWbiOrFallback(String wbiUrl,
                                               String fallbackUrl)
            throws IOException, JSONException {
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                JSONObject signed = NetWorkUtil.getJson(
                        ConfInfoApi.signWBI(wbiUrl));
                if (signed.optInt("code", -1) == 0
                        && signed.has("data")
                        && !signed.isNull("data"))
                    return signed;
            } catch (Exception ignored) {
            }
            if (attempt == 0) {
                SharedPreferencesUtil.putInt("last_wbi", 0);
                SharedPreferencesUtil.putString("wbi_mixin_key", "");
                try {
                    Thread.sleep(250);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        return getJsonWithRetry(fallbackUrl);
    }

    public static int followUser(long mid, boolean isFollow) throws IOException, JSONException {
        String url = "https://api.bilibili.com/x/relation/modify?";
        String arg = "fid=" + mid + "&csrf=" + NetWorkUtil.getInfoFromCookie("bili_jct", SharedPreferencesUtil.getString(SharedPreferencesUtil.cookies, ""));
        if (isFollow) arg += "&act=1"; //关注
        else arg += "&act=2"; //取消关注
        JSONObject all = new JSONObject(Objects.requireNonNull(NetWorkUtil.post(url, arg, NetWorkUtil.webHeaders).body()).string());
        return all.getInt("code");
    }

    public static void exitLogin() {
        try {
            String url = "https://passport.bilibili.com/login/exit/v2";
            NetWorkUtil.get(url, NetWorkUtil.webHeaders);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public static int addContract(long upMid) throws IOException, JSONException {
        String url = "https://api.bilibili.com/x/v1/contract/add_contract";
        String csrf = NetWorkUtil.getInfoFromCookie("bili_jct", SharedPreferencesUtil.getString(SharedPreferencesUtil.cookies, ""));
        String arg = "aid=&up_mid=" + upMid + "&source=4&scene=105&platform=web&mobi_app=pc&csrf=" + csrf;
        JSONObject all = new JSONObject(Objects.requireNonNull(NetWorkUtil.post(url, arg, NetWorkUtil.webHeaders).body()).string());
        return all.getInt("code");
    }

    public static JSONObject getMedalWall(long targetId) throws IOException, JSONException {
        String url = "https://api.live.bilibili.com/xlive/web-ucenter/user/MedalWall?target_id=" + targetId;
        JSONObject all = NetWorkUtil.getJson(url, NetWorkUtil.webHeaders);
        if (all.has("data") && !all.isNull("data")) {
            return all.getJSONObject("data");
        }
        return null;
    }

    public static JSONObject updateUserSign(String userSign) throws IOException, JSONException {
        String url = "https://api.bilibili.com/x/member/web/sign/update";
        String csrf = NetWorkUtil.getInfoFromCookie("bili_jct", SharedPreferencesUtil.getString(SharedPreferencesUtil.cookies, ""));
        String arg = "csrf=" + csrf;
        if (userSign != null) {
            arg += "&user_sign=" + java.net.URLEncoder.encode(userSign, "UTF-8");
        }
        JSONObject all = new JSONObject(Objects.requireNonNull(NetWorkUtil.post(url, arg, NetWorkUtil.webHeaders).body()).string());
        return all;
    }
}
