package com.RobinNotBad.BiliClient.helper.sql;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.model.CacheCategory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class CacheCategoryStore {
    public static final long UNCLASSIFIED = 0;
    public static final String UNCLASSIFIED_NAME = "未分类";

    private CacheCategoryStore() {
    }

    public static ArrayList<CacheCategory> getCategories() {
        ArrayList<CacheCategory> categories = new ArrayList<>();
        SQLiteDatabase database = new CacheCategorySqlHelper(
                BiliTerminal.context).getReadableDatabase();
        Cursor cursor = database.rawQuery(
                "select id,name,cover from cache_category " +
                        "order by sort_order,id", null);
        try {
            while (cursor.moveToNext()) {
                CacheCategory category = new CacheCategory(
                        cursor.getLong(0), cursor.getString(1));
                category.cover = cursor.getString(2);
                categories.add(category);
            }
        } finally {
            cursor.close();
            database.close();
        }
        return categories;
    }

    public static CacheCategory getCategory(long categoryId) {
        if (categoryId == UNCLASSIFIED)
            return new CacheCategory(UNCLASSIFIED, UNCLASSIFIED_NAME);
        SQLiteDatabase database = new CacheCategorySqlHelper(
                BiliTerminal.context).getReadableDatabase();
        Cursor cursor = database.rawQuery(
                "select id,name,cover from cache_category where id=? limit 1",
                new String[]{String.valueOf(categoryId)});
        try {
            if (!cursor.moveToFirst()) return null;
            CacheCategory category = new CacheCategory(
                    cursor.getLong(0), cursor.getString(1));
            category.cover = cursor.getString(2);
            return category;
        } finally {
            cursor.close();
            database.close();
        }
    }

    public static long createCategory(String name) {
        String cleanName = validateName(name);
        SQLiteDatabase database = new CacheCategorySqlHelper(
                BiliTerminal.context).getWritableDatabase();
        try {
            ContentValues values = new ContentValues();
            values.put("name", cleanName);
            values.put("cover", "");
            values.put("sort_order", nextCategorySortOrder(database));
            values.put("created_at", System.currentTimeMillis());
            return database.insertOrThrow("cache_category", null, values);
        } finally {
            database.close();
        }
    }

    public static void renameCategory(long categoryId, String name) {
        String cleanName = validateName(name);
        SQLiteDatabase database = new CacheCategorySqlHelper(
                BiliTerminal.context).getWritableDatabase();
        try {
            ContentValues values = new ContentValues();
            values.put("name", cleanName);
            database.update("cache_category", values, "id=?",
                    new String[]{String.valueOf(categoryId)});
        } finally {
            database.close();
        }
    }

    public static void deleteCategory(long categoryId) {
        SQLiteDatabase database = new CacheCategorySqlHelper(
                BiliTerminal.context).getWritableDatabase();
        database.beginTransaction();
        try {
            database.delete("cache_video_category", "category_id=?",
                    new String[]{String.valueOf(categoryId)});
            database.delete("cache_category", "id=?",
                    new String[]{String.valueOf(categoryId)});
            database.setTransactionSuccessful();
        } finally {
            database.endTransaction();
            database.close();
        }
    }

    public static void assignVideo(String itemKey, long categoryId, String cover) {
        SQLiteDatabase database = new CacheCategorySqlHelper(
                BiliTerminal.context).getWritableDatabase();
        database.beginTransaction();
        try {
            ContentValues relation = new ContentValues();
            relation.put("item_key", itemKey);
            relation.put("category_id", categoryId);
            relation.put("sort_order", nextVideoSortOrder(database, categoryId));
            relation.put("updated_at", System.currentTimeMillis());
            database.insertWithOnConflict("cache_video_category", null,
                    relation, SQLiteDatabase.CONFLICT_REPLACE);

            if (categoryId != UNCLASSIFIED) {
                Cursor cursor = database.rawQuery(
                        "select cover from cache_category where id=? limit 1",
                        new String[]{String.valueOf(categoryId)});
                boolean needsCover = true;
                try {
                    if (cursor.moveToFirst()) {
                        String current = cursor.getString(0);
                        needsCover = current == null || current.isEmpty();
                    }
                } finally {
                    cursor.close();
                }
                if (needsCover && cover != null && !cover.isEmpty()) {
                    ContentValues category = new ContentValues();
                    category.put("cover", cover);
                    database.update("cache_category", category, "id=?",
                            new String[]{String.valueOf(categoryId)});
                }
            }
            database.setTransactionSuccessful();
        } finally {
            database.endTransaction();
            database.close();
        }
    }

    public static void removeVideo(String itemKey) {
        SQLiteDatabase database = new CacheCategorySqlHelper(
                BiliTerminal.context).getWritableDatabase();
        try {
            database.delete("cache_video_category", "item_key=?",
                    new String[]{itemKey});
        } finally {
            database.close();
        }
    }

    public static void updateCover(long categoryId, String cover) {
        SQLiteDatabase database = new CacheCategorySqlHelper(
                BiliTerminal.context).getWritableDatabase();
        try {
            ContentValues values = new ContentValues();
            values.put("cover", cover == null ? "" : cover);
            database.update("cache_category", values, "id=?",
                    new String[]{String.valueOf(categoryId)});
        } finally {
            database.close();
        }
    }

    public static Map<String, Long> getAssignments() {
        HashMap<String, Long> assignments = new HashMap<>();
        SQLiteDatabase database = new CacheCategorySqlHelper(
                BiliTerminal.context).getReadableDatabase();
        Cursor cursor = database.rawQuery(
                "select item_key,category_id from cache_video_category where category_id is not null",
                null);
        try {
            while (cursor.moveToNext())
                assignments.put(cursor.getString(0), cursor.getLong(1));
        } finally {
            cursor.close();
            database.close();
        }
        return assignments;
    }

    public static Map<String, Integer> getVideoOrder(long categoryId) {
        HashMap<String, Integer> order = new HashMap<>();
        SQLiteDatabase database = new CacheCategorySqlHelper(
                BiliTerminal.context).getReadableDatabase();
        Cursor cursor = database.rawQuery(
                "select item_key,sort_order from cache_video_category " +
                        "where category_id=?",
                new String[]{String.valueOf(categoryId)});
        try {
            while (cursor.moveToNext())
                order.put(cursor.getString(0), cursor.getInt(1));
        } finally {
            cursor.close();
            database.close();
        }
        return order;
    }

    public static void reorderCategories(List<Long> ids) {
        if (ids == null || ids.isEmpty()) return;
        SQLiteDatabase database = new CacheCategorySqlHelper(
                BiliTerminal.context).getWritableDatabase();
        database.beginTransaction();
        try {
            ContentValues values = new ContentValues();
            for (int i = 0; i < ids.size(); i++) {
                values.put("sort_order", i);
                database.update("cache_category", values, "id=?",
                        new String[]{String.valueOf(ids.get(i))});
            }
            database.setTransactionSuccessful();
        } finally {
            database.endTransaction();
            database.close();
        }
    }

    public static void reorderVideos(long categoryId, List<String> itemKeys) {
        if (itemKeys == null || itemKeys.isEmpty()) return;
        SQLiteDatabase database = new CacheCategorySqlHelper(
                BiliTerminal.context).getWritableDatabase();
        database.beginTransaction();
        try {
            for (int i = 0; i < itemKeys.size(); i++) {
                String itemKey = itemKeys.get(i);
                ContentValues insert = new ContentValues();
                insert.put("item_key", itemKey);
                insert.put("category_id", categoryId);
                insert.put("sort_order", i);
                insert.put("updated_at", System.currentTimeMillis());
                database.insertWithOnConflict("cache_video_category", null,
                        insert, SQLiteDatabase.CONFLICT_IGNORE);

                ContentValues update = new ContentValues();
                update.put("sort_order", i);
                update.put("updated_at", System.currentTimeMillis());
                database.update("cache_video_category", update,
                        "item_key=? and category_id=?",
                        new String[]{itemKey, String.valueOf(categoryId)});
            }
            database.setTransactionSuccessful();
        } finally {
            database.endTransaction();
            database.close();
        }
    }

    private static int nextCategorySortOrder(SQLiteDatabase database) {
        Cursor cursor = database.rawQuery(
                "select coalesce(max(sort_order),-1)+1 from cache_category",
                null);
        try {
            return cursor.moveToFirst() ? cursor.getInt(0) : 0;
        } finally {
            cursor.close();
        }
    }

    private static int nextVideoSortOrder(SQLiteDatabase database,
                                          long categoryId) {
        Cursor cursor = database.rawQuery(
                "select coalesce(max(sort_order),-1)+1 " +
                        "from cache_video_category where category_id=?",
                new String[]{String.valueOf(categoryId)});
        try {
            return cursor.moveToFirst() ? cursor.getInt(0) : 0;
        } finally {
            cursor.close();
        }
    }

    private static String validateName(String name) {
        String cleanName = name == null ? "" : name.trim();
        if (cleanName.isEmpty())
            throw new IllegalArgumentException("分类名称不能为空");
        if (cleanName.length() > 40)
            throw new IllegalArgumentException("分类名称不能超过40个字符");
        if (UNCLASSIFIED_NAME.equals(cleanName))
            throw new IllegalArgumentException("“未分类”是系统分类名称");
        return cleanName;
    }
}
