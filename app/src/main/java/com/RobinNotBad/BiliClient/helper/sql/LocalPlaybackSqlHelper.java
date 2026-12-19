package com.RobinNotBad.BiliClient.helper.sql;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import androidx.annotation.Nullable;

public class LocalPlaybackSqlHelper extends SQLiteOpenHelper {
    public LocalPlaybackSqlHelper(@Nullable Context context) {
        super(context, "local_playback.db", null, 4);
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
        db.execSQL("create index playback_progress_cache on playback_progress(cache_key)");
        db.execSQL("create table playback_event(" +
                "event_id text primary key," +
                "account_mid integer not null," +
                "aid integer not null," +
                "cid integer not null," +
                "start_ts integer not null," +
                "position_sec integer not null default 0," +
                "watched_ms integer not null default 0," +
                "part_title text not null default ''," +
                "video_duration_sec integer not null default 0," +
                "max_play_progress_sec integer not null default 0," +
                "completed integer not null default 0," +
                "click_reported integer not null default 0," +
                "history_reported integer not null default 0," +
                "created_at integer not null," +
                "updated_at integer not null," +
                "retry_count integer not null default 0," +
                "active integer not null default 1," +
                "last_error text not null default '')");
        db.execSQL("create index playback_event_account on playback_event(account_mid, updated_at)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            // v1 的上报表缺少后续字段，旧待上报记录可直接丢弃，
            // playback_progress 表不受影响。
            db.execSQL("drop table if exists playback_event");
        }
        // repair.5/6 使用 v3，只保留进度表。恢复到带离线上报的版本时重新建表；
        // 从 repair.4(v2) 升级时已有同结构表，则保持不变。
        db.execSQL("create table if not exists playback_event(" +
                "event_id text primary key," +
                "account_mid integer not null," +
                "aid integer not null," +
                "cid integer not null," +
                "start_ts integer not null," +
                "position_sec integer not null default 0," +
                "watched_ms integer not null default 0," +
                "part_title text not null default ''," +
                "video_duration_sec integer not null default 0," +
                "max_play_progress_sec integer not null default 0," +
                "completed integer not null default 0," +
                "click_reported integer not null default 0," +
                "history_reported integer not null default 0," +
                "created_at integer not null," +
                "updated_at integer not null," +
                "retry_count integer not null default 0," +
                "active integer not null default 1," +
                "last_error text not null default '')");
        db.execSQL("create index if not exists playback_event_account " +
                "on playback_event(account_mid, updated_at)");
    }
}
