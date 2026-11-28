package com.RobinNotBad.BiliClient.api;

import android.util.Log;
import android.util.Pair;

import com.RobinNotBad.BiliClient.model.Collection;
import com.RobinNotBad.BiliClient.model.FavoriteFolder;
import com.RobinNotBad.BiliClient.model.Opus;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.StringUtil;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

//收藏API

public class FavoriteApi {
    // TODO 合集收藏

    public static ArrayList<FavoriteFolder> getFavoriteFolders(long mid) throws IOException, JSONException {
        try {
            return getFavoriteFoldersPaged(mid);
        } catch (IOException | JSONException pagedError) {
            Log.w("FavoriteApi", "分页收藏夹目录加载失败，尝试完整目录", pagedError);
            try {
                return getFavoriteFoldersAll(mid);
            } catch (IOException | JSONException allError) {
                IOException failure = new IOException("收藏夹目录加载失败：分页接口和完整目录接口均不可用", allError);
                failure.addSuppressed(pagedError);
                throw failure;
            }
        }
    }

    private static ArrayList<FavoriteFolder> getFavoriteFoldersPaged(long mid) throws IOException, JSONException {
        ArrayList<FavoriteFolder> folderList = new ArrayList<>();
        int page = 1;
        boolean hasMore;
        do {
            String url = "https://api.bilibili.com/x/v3/fav/folder/created/list" + new NetWorkUtil.FormData()
                    .setUrlParam(true)
                    .put("type", 2)
                    .put("up_mid", mid)
                    .put("pn", page)
                    .put("ps", 50);
            JSONObject result = NetWorkUtil.getJson(url);
            if (result.getInt("code") != 0) {
                throw new IOException("获取收藏夹失败：" + result.optString("message"));
            }
            JSONObject data = result.getJSONObject("data");
            JSONArray list = data.optJSONArray("list");
            for (int i = 0; list != null && i < list.length(); i++) {
                folderList.add(parseFavoriteFolder(list.getJSONObject(i)));
            }
            hasMore = data.getBoolean("has_more");
            page++;
        } while (hasMore);
        return folderList;
    }

    private static ArrayList<FavoriteFolder> getFavoriteFoldersAll(long mid) throws IOException, JSONException {
        String url = "https://api.bilibili.com/x/v3/fav/folder/created/list-all" + new NetWorkUtil.FormData()
                .setUrlParam(true)
                .put("type", 2)
                .put("up_mid", mid);
        JSONObject result = NetWorkUtil.getJson(url);
        if (result.getInt("code") != 0) {
            throw new IOException("获取收藏夹失败：" + result.optString("message"));
        }

        ArrayList<FavoriteFolder> folderList = new ArrayList<>();
        JSONArray list = result.getJSONObject("data").optJSONArray("list");
        for (int i = 0; list != null && i < list.length(); i++) {
            folderList.add(parseFavoriteFolder(list.getJSONObject(i)));
        }
        return folderList;
    }

    private static FavoriteFolder parseFavoriteFolder(JSONObject folder) throws JSONException {
        FavoriteFolder favoriteFolder = new FavoriteFolder();
        favoriteFolder.id = folder.getLong("fid");
        favoriteFolder.mediaId = folder.getLong("id");
        favoriteFolder.name = folder.getString("title");
        favoriteFolder.cover = folder.optString("cover", "");
        favoriteFolder.videoCount = folder.getInt("media_count");
        favoriteFolder.isDefault = "默认收藏夹".equals(favoriteFolder.name);
        return favoriteFolder;
    }

    public static String getFavoriteFolderCover(long mediaId) throws IOException, JSONException {
        String url = "https://api.bilibili.com/x/v3/fav/folder/info?media_id=" + mediaId;
        JSONObject result = NetWorkUtil.getJson(url);
        if (result.getInt("code") != 0) return "";
        return result.getJSONObject("data").optString("cover", "");
    }

    /**
     * 获取收藏的合集
     *
     * @param mid            目标用户
     * @param page           页数
     * @param collectionList collection对象List
     * @return 返回码与has_more
     */
    public static Pair<Integer, Boolean> getFavoritedCollections(long mid, int page, List<Collection> collectionList) throws JSONException, IOException {
        String url = "https://api.bilibili.com/x/v3/fav/folder/collected/list" + new NetWorkUtil.FormData()
                .setUrlParam(true)
                .put("platform", "web")
                .put("up_mid", mid)
                .put("pn", page)
                .put("ps", 10);
        JSONObject result = NetWorkUtil.getJson(url);
        JSONObject data = result.optJSONObject("data");
        boolean has_more = false;
        if (data != null) {
            has_more = data.optBoolean("has_more", false);
            JSONArray list = data.optJSONArray("list");
            if (list != null) {
                for (int i = 0; i < list.length(); i++) {
                    JSONObject item = list.getJSONObject(i);
                    Collection collection = new Collection();
                    collection.id = item.optInt("id", -1);
                    collection.mid = item.optLong("mid", -1);
                    collection.title = item.optString("title");
                    collection.cover = item.optString("cover");
                    collection.intro = item.optString("intro");
                    collection.view = StringUtil.toWan(item.optInt("view_count", -1));
                    collectionList.add(collection);
                }
            }
        }
        return new Pair<>(result.optInt("code", -1), has_more);
    }

    public static int getFolderVideos(long mid, long fid, int page, ArrayList<VideoCard> videoList) throws IOException, JSONException {
        String url = "https://api.bilibili.com/x/space/fav/arc?vmid=" + mid
                + "&ps=30&fid=" + fid + "&tid=0&keyword=&pn=" + page + "&order=fav_time";
        JSONObject result = NetWorkUtil.getJson(url);
        JSONObject data = result.getJSONObject("data");
        if (data.has("archives") && !data.isNull("archives")) {
            JSONArray archives = data.getJSONArray("archives");
            if (archives.length() != 0) {
                for (int i = 0; i < archives.length(); i++) {
                    JSONObject video = archives.getJSONObject(i);
                    String title = video.getString("title");
                    String cover = video.getString("pic");
                    long aid = video.getLong("aid");

                    JSONObject owner = video.getJSONObject("owner");
                    String upName = owner.getString("name");

                    JSONObject stat = video.getJSONObject("stat");
                    String view = StringUtil.toWan(stat.getLong("view")) + "观看";
                    videoList.add(new VideoCard(title, upName, view, cover, aid, ""));
                }
                return 0;
            } else return 1;
        } else return -1;
    }

    public static boolean getFavouriteOpus(ArrayList<Opus> list, int page) throws IOException, JSONException {
        String url = "https://api.bilibili.com/x/polymer/web-dynamic/v1/opus/favlist?page_size=10&page=" + page;
        JSONObject result = NetWorkUtil.getJson(url);
        Log.e("OpusFav", result.toString());
        boolean hasMore = result.getJSONObject("data").getBoolean("has_more");
        if (!hasMore) Log.e("图文", "没有更多啦");
        JSONArray items = result.getJSONObject("data").getJSONArray("items");

        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.getJSONObject(i);
            Opus opus = new Opus();
            opus.content = item.optString("content");
            opus.cover = item.optString("cover");
            opus.title = item.optString("title");
            if (opus.title.isEmpty()) opus.title = opus.content;
            opus.id = Long.parseLong(item.getString("opus_id"));
            opus.pubTime = item.optString("time_text");
            list.add(opus);
        }

        return hasMore;
    }

    public static void getFavoriteState(long aid, ArrayList<String> folderList, ArrayList<Long> fidList, ArrayList<Boolean> stateList) throws IOException, JSONException {
        String url = "https://api.bilibili.com/x/v3/fav/folder/created/list-all?type=2&jsonp=jsonp&rid=" + aid + "&up_mid=" + SharedPreferencesUtil.getLong("mid", 0);
        JSONObject result = NetWorkUtil.getJson(url);
        JSONObject data = result.getJSONObject("data");

        if (data.has("list") && !data.isNull("list")) {
            JSONArray list = data.getJSONArray("list");
            for (int i = 0; i < list.length(); i++) {
                JSONObject folder = list.getJSONObject(i);
                folderList.add(folder.getString("title"));
                fidList.add(folder.getLong("fid"));
                stateList.add(folder.getInt("fav_state") == 1);
            }
        }
    }

    public static int addFavorite(long aid, long fid) throws IOException, JSONException {
        String strMid = String.valueOf(SharedPreferencesUtil.getLong("mid", 0));
        String addFid = fid + strMid.substring(strMid.length() - 2);
        String url = "https://api.bilibili.com/medialist/gateway/coll/resource/deal";
        String per = "rid=" + aid + "&type=2&add_media_ids=" + addFid + "&del_media_ids=&csrf=" + SharedPreferencesUtil.getString("csrf", "");

        JSONObject result = new JSONObject(Objects.requireNonNull(NetWorkUtil.post(url, per, NetWorkUtil.webHeaders).body()).string());
        Log.e("debug-添加收藏", result.toString());
        return result.getInt("code");
    }


    public static int deleteFavorite(long aid, long fid) throws IOException, JSONException {
        String strMid = String.valueOf(SharedPreferencesUtil.getLong("mid", 0));
        String delFid = fid + strMid.substring(strMid.length() - 2);    //腕上哔哩那边是错的，fid后面要加上mid的后两位而不是定值，虽然这不影响什么
        String url = "https://api.bilibili.com/medialist/gateway/coll/resource/batch/del";
        String per = "resources=" + aid + ":2&media_id=" + delFid + "&csrf=" + SharedPreferencesUtil.getString("csrf", "");

        JSONObject result = new JSONObject(Objects.requireNonNull(NetWorkUtil.post(url, per, NetWorkUtil.webHeaders).body()).string());
        Log.e("debug-删除收藏", result.toString());
        return result.getInt("code");
    }

    public static int addFolder(String title, String intro, int privacy) throws IOException, JSONException {
        String url = "https://api.bilibili.com/x/v3/fav/folder/add";
        NetWorkUtil.FormData formData = new NetWorkUtil.FormData()
                .put("title", title)
                .put("intro", intro != null ? intro : "")
                .put("privacy", privacy)
                .put("csrf", SharedPreferencesUtil.getString("csrf", ""));
        String data = formData.toString();
        JSONObject result = new JSONObject(Objects.requireNonNull(NetWorkUtil.post(url, data, NetWorkUtil.webHeaders).body()).string());
        Log.e("debug-新建收藏夹", result.toString());
        return result.getInt("code");
    }

    public static int editFolder(long mediaId, String title, String intro, int privacy) throws IOException, JSONException {
        String url = "https://api.bilibili.com/x/v3/fav/folder/edit";
        NetWorkUtil.FormData formData = new NetWorkUtil.FormData()
                .put("media_id", mediaId)
                .put("title", title)
                .put("intro", intro != null ? intro : "")
                .put("privacy", privacy)
                .put("csrf", SharedPreferencesUtil.getString("csrf", ""));
        String data = formData.toString();
        JSONObject result = new JSONObject(Objects.requireNonNull(NetWorkUtil.post(url, data, NetWorkUtil.webHeaders).body()).string());
        Log.e("debug-修改收藏夹", result.toString());
        return result.getInt("code");
    }

    public static int deleteFolder(long mediaId) throws IOException, JSONException {
        String url = "https://api.bilibili.com/x/v3/fav/folder/del";
        NetWorkUtil.FormData formData = new NetWorkUtil.FormData()
                .put("media_ids", String.valueOf(mediaId))
                .put("csrf", SharedPreferencesUtil.getString("csrf", ""));
        String data = formData.toString();
        JSONObject result = new JSONObject(Objects.requireNonNull(NetWorkUtil.post(url, data, NetWorkUtil.webHeaders).body()).string());
        Log.e("debug-删除收藏夹", result.toString());
        return result.getInt("code");
    }

}
