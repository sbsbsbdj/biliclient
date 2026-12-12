package com.RobinNotBad.BiliClient.helper.sql;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import androidx.annotation.Nullable;

public class LocalPlaybackSqlHelper extends SQLiteOpenHelper {
    public LocalPlaybackSqlHelper(@Nullable Context context) {
        super(context, "local_playback.db", null, 3);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("create table playback_progress(" +
                "progress_key text primary key," +
                "cache_key text not null," +
                "episode_key text not null," +
                "aid integer not null default 0," +
                "cid integer not null default 0," +
                "position_ms integer not null default 0," +
                "duration_ms integer not null default 0," +
                "completed integer not null default 0," +
                "updated_at integer not null default 0)");
        db.execSQL("create index playback_progress_cache " +
                "on playback_progress(cache_key)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 3) {
            db.execSQL("drop table if exists playback_event");
        }
    }
}
