package com.RobinNotBad.BiliClient.model;

import android.os.Parcel;
import android.os.Parcelable;

import androidx.annotation.NonNull;

public class LocalEpisode implements Parcelable {
    public String episodeKey = "";
    public String title = "";
    public String mediaPath = "";
    public String danmakuPath = "";
    public long aid;
    public long cid;
    public long size;
    public long positionMs;
    public long durationMs;
    public boolean completed;

    public LocalEpisode() {
    }

    protected LocalEpisode(Parcel in) {
        episodeKey = safe(in.readString());
        title = safe(in.readString());
        mediaPath = safe(in.readString());
        danmakuPath = safe(in.readString());
        aid = in.readLong();
        cid = in.readLong();
        size = in.readLong();
        positionMs = in.readLong();
        durationMs = in.readLong();
        completed = in.readInt() != 0;
    }

    public static final Creator<LocalEpisode> CREATOR = new Creator<>() {
        @Override
        public LocalEpisode createFromParcel(Parcel in) {
            return new LocalEpisode(in);
        }

        @Override
        public LocalEpisode[] newArray(int size) {
            return new LocalEpisode[size];
        }
    };

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(@NonNull Parcel dest, int flags) {
        dest.writeString(episodeKey);
        dest.writeString(title);
        dest.writeString(mediaPath);
        dest.writeString(danmakuPath);
        dest.writeLong(aid);
        dest.writeLong(cid);
        dest.writeLong(size);
        dest.writeLong(positionMs);
        dest.writeLong(durationMs);
        dest.writeInt(completed ? 1 : 0);
    }

    public float progressFraction() {
        if (durationMs <= 0 || positionMs <= 0) return 0;
        return Math.max(0f, Math.min(1f, (float) positionMs / durationMs));
    }

    public String progressLabel() {
        if (completed) return "已看完";
        if (durationMs > 0 && positionMs > 5000)
            return "已看 " + Math.round(progressFraction() * 100) + "%";
        return "";
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }
}
