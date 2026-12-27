package com.RobinNotBad.BiliClient.helper.sql;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import androidx.annotation.Nullable;

public class CacheCategorySqlHelper extends SQLiteOpenHelper {
    public CacheCategorySqlHelper(@Nullable Context context) {
        super(context, "cache_category.db", null, 5);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("create table cache_category(" +
                "id INTEGER primary key autoincrement," +
                "name TEXT NOT NULL," +
                "cover TEXT NOT NULL DEFAULT ''," +
                "parent_id INTEGER NOT NULL DEFAULT 0," +
                "sort_order INTEGER NOT NULL DEFAULT 0," +
                "created_at BIGINT NOT NULL)");
        db.execSQL("create unique index cache_category_name_parent " +
                "on cache_category(parent_id,name)");
        db.execSQL("create table cache_video_category(" +
                "item_key TEXT primary key," +
                "category_id INTEGER," +
                "sort_order INTEGER NOT NULL DEFAULT 0," +
                "updated_at BIGINT NOT NULL)");
        db.execSQL("create index cache_video_category_category " +
                "on cache_video_category(category_id)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            db.execSQL("drop table if exists cache_item");
            db.execSQL("drop table if exists cache_folder");
            db.execSQL("drop table if exists cache_video_category");
            db.execSQL("drop table if exists cache_category");
            onCreate(db);
            return;
        }
        if (oldVersion < 3) {
            db.execSQL("alter table cache_category add column " +
                    "sort_order INTEGER NOT NULL DEFAULT 0");
            db.execSQL("alter table cache_video_category add column " +
                    "sort_order INTEGER NOT NULL DEFAULT 0");
            db.execSQL("update cache_category set sort_order=id");
            db.execSQL("update cache_video_category set sort_order=rowid");
        }
        if (oldVersion < 4) {
            db.execSQL("alter table cache_category add column " +
                    "parent_id INTEGER NOT NULL DEFAULT 0");
            db.execSQL("drop index if exists cache_category_name");
            db.execSQL("create unique index if not exists " +
                    "cache_category_name_parent " +
                    "on cache_category(parent_id,name)");
        }
        if (oldVersion < 5) {
            // v4 stored child folders and videos in two independent orders.
            // Shift videos after existing child folders so the initial
            // combined list matches the previous display order.
            db.execSQL("update cache_video_category " +
                    "set sort_order = sort_order + coalesce((" +
                    "select max(c.sort_order) + 1 from cache_category c " +
                    "where c.parent_id = cache_video_category.category_id" +
                    "),0) where category_id > 0");
        }
    }
}
