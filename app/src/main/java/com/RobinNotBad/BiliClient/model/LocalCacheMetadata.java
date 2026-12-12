package com.RobinNotBad.BiliClient.model;

import org.json.JSONException;
import org.json.JSONObject;

import androidx.core.util.AtomicFile;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.Charset;

public class LocalCacheMetadata {
    private static final Charset UTF_8 = Charset.forName("UTF-8");
    public long aid;
    public long cid;
    public String title = "";
    public String partTitle = "";
    public String downloadType = "video";

    public static LocalCacheMetadata read(File folder) {
        File file = new File(folder, "metadata.json");
        if (!file.isFile()) return null;
        try {
            byte[] bytes = new AtomicFile(file).readFully();
            JSONObject json = new JSONObject(new String(bytes, UTF_8));
            LocalCacheMetadata metadata = new LocalCacheMetadata();
            metadata.aid = json.optLong("aid", 0);
            metadata.cid = json.optLong("cid", 0);
            metadata.title = json.optString("title", "");
            metadata.partTitle = json.optString("partTitle", "");
            metadata.downloadType = json.optString("downloadType", "video");
            return metadata;
        } catch (IOException | JSONException e) {
            return null;
        }
    }

    public void write(File folder) throws IOException {
        try {
            JSONObject json = new JSONObject()
                    .put("aid", aid)
                    .put("cid", cid)
                    .put("title", title == null ? "" : title)
                    .put("partTitle", partTitle == null ? "" : partTitle)
                    .put("downloadType", downloadType == null ? "video" : downloadType);
            AtomicFile atomicFile = new AtomicFile(new File(folder, "metadata.json"));
            FileOutputStream output = atomicFile.startWrite();
            boolean committed = false;
            try {
                output.write(json.toString().getBytes(UTF_8));
                atomicFile.finishWrite(output);
                committed = true;
            } finally {
                if (!committed) atomicFile.failWrite(output);
            }
        } catch (JSONException e) {
            throw new IOException("无法生成缓存元数据", e);
        }
    }
}
