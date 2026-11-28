package com.RobinNotBad.BiliClient.helper.sql;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import androidx.annotation.Nullable;

import com.RobinNotBad.BiliClient.util.MsgUtil;

public class DownloadSqlHelper extends SQLiteOpenHelper {
    public static final int VERSION = 5;

    public DownloadSqlHelper(@Nullable Context context) {
        super(context, "download.db", null, VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("create table download(id INTEGER primary key autoincrement," +
                "type TEXT," +
                "state TEXT," +
                "aid BIGINT," +
                "cid BIGINT," +
                "qn INTEGER," +
                "title TEXT," +
                "child TEXT," +
                "cover TEXT," +
                "download_type TEXT DEFAULT 'video'," + // 下载类型：video(完整视频), audio_only(仅音频)
                "audio_url TEXT," +
                "downloaded_bytes BIGINT DEFAULT 0," +
                "total_bytes BIGINT DEFAULT 0," +
                "progress_stage TEXT DEFAULT ''," +
                "error_reason TEXT DEFAULT ''," +
                "updated_at BIGINT DEFAULT 0)"); // 音频流URL
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        try {
            ensureColumn(db, "download_type", "TEXT DEFAULT 'video'");
            ensureColumn(db, "audio_url", "TEXT");
            ensureColumn(db, "downloaded_bytes", "BIGINT DEFAULT 0");
            ensureColumn(db, "total_bytes", "BIGINT DEFAULT 0");
            ensureColumn(db, "progress_stage", "TEXT DEFAULT ''");
            ensureColumn(db, "error_reason", "TEXT DEFAULT ''");
            ensureColumn(db, "updated_at", "BIGINT DEFAULT 0");
        } catch (Throwable e) {
            MsgUtil.err(e);
        }
    }

    private static void ensureColumn(SQLiteDatabase db, String column, String definition) {
        android.database.Cursor cursor = db.rawQuery("PRAGMA table_info(download)", null);
        try {
            while (cursor.moveToNext()) {
                if (column.equals(cursor.getString(cursor.getColumnIndexOrThrow("name"))))
                    return;
            }
        } finally {
            cursor.close();
        }
        db.execSQL("ALTER TABLE download ADD COLUMN " + column + " " + definition);
    }
}
