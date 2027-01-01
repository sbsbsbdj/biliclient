package com.RobinNotBad.BiliClient.helper.sql;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.model.CacheCategory;
import com.RobinNotBad.BiliClient.util.LocalCacheScanner;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class CacheCategoryStore {
    public static final long UNCLASSIFIED = 0;
    public static final String UNCLASSIFIED_NAME = "未分类";
    public static final int MOVE_RESULT_INVALID = 0;
    public static final int MOVE_RESULT_MOVED = 1;
    public static final int MOVE_RESULT_CYCLE = -1;
    public static final int MOVE_RESULT_NAME_CONFLICT = -2;

    private static volatile CacheCategorySqlHelper helper;

    private CacheCategoryStore() {
    }

    private static CacheCategorySqlHelper getHelper() {
        if (helper == null) {
            synchronized (CacheCategoryStore.class) {
                if (helper == null)
                    helper = new CacheCategorySqlHelper(BiliTerminal.context);
            }
        }
        return helper;
    }

    public static ArrayList<CacheCategory> getCategories() {
        ArrayList<CacheCategory> categories = new ArrayList<>();
        SQLiteDatabase database = getHelper().getReadableDatabase();
        Cursor cursor = database.rawQuery(
                "select id,name,cover,parent_id,sort_order " +
                        "from cache_category " +
                        "order by sort_order,id", null);
        try {
            while (cursor.moveToNext()) {
                CacheCategory category = new CacheCategory(
                        cursor.getLong(0), cursor.getString(1));
                category.cover = cursor.getString(2);
                category.parentId = cursor.getLong(3);
                category.sortOrder = cursor.getInt(4);
                categories.add(category);
            }
        } finally {
            cursor.close();
        }
        return categories;
    }

    public static CacheCategory getCategory(long categoryId) {
        if (categoryId == UNCLASSIFIED)
            return new CacheCategory(UNCLASSIFIED, UNCLASSIFIED_NAME);
        SQLiteDatabase database = getHelper().getReadableDatabase();
        Cursor cursor = database.rawQuery(
                "select id,name,cover,parent_id,sort_order " +
                        "from cache_category " +
                        "where id=? limit 1",
                new String[]{String.valueOf(categoryId)});
        try {
            if (!cursor.moveToFirst()) return null;
            CacheCategory category = new CacheCategory(
                    cursor.getLong(0), cursor.getString(1));
            category.cover = cursor.getString(2);
            category.parentId = cursor.getLong(3);
            category.sortOrder = cursor.getInt(4);
            return category;
        } finally {
            cursor.close();
        }
    }

    public static long createCategory(String name) {
        return createCategory(name, 0);
    }

    public static long createCategory(String name, long parentId) {
        String cleanName = validateName(name);
        if (parentId < 0)
            throw new IllegalArgumentException("父分类不存在");
        SQLiteDatabase database = getHelper().getWritableDatabase();
        try {
            if (parentId > 0 && !categoryExists(database, parentId))
                throw new IllegalArgumentException("父分类不存在");
            ContentValues values = new ContentValues();
            values.put("name", cleanName);
            values.put("cover", "");
            values.put("parent_id", parentId);
            values.put("sort_order", parentId == 0
                    ? nextCategorySortOrder(database, 0)
                    : nextCombinedSortOrder(database, parentId));
            values.put("created_at", System.currentTimeMillis());
            long categoryId = database.insertOrThrow("cache_category", null, values);
            LocalCacheScanner.invalidateMetadata();
            return categoryId;
        } finally {
        }
    }

    public static void renameCategory(long categoryId, String name) {
        String cleanName = validateName(name);
        SQLiteDatabase database = getHelper().getWritableDatabase();
        try {
            ContentValues values = new ContentValues();
            values.put("name", cleanName);
            int updated = database.update("cache_category", values, "id=?",
                    new String[]{String.valueOf(categoryId)});
            if (updated > 0)
                LocalCacheScanner.invalidateMetadata();
        } finally {
        }
    }

    public static void deleteCategory(long categoryId) {
        SQLiteDatabase database = getHelper().getWritableDatabase();
        database.beginTransaction();
        try {
            ArrayList<Long> ids = collectCategoryTree(database, categoryId);
            if (!ids.isEmpty()) {
                StringBuilder placeholders = new StringBuilder();
                String[] args = new String[ids.size()];
                for (int i = 0; i < ids.size(); i++) {
                    if (i > 0) placeholders.append(',');
                    placeholders.append('?');
                    args[i] = String.valueOf(ids.get(i));
                }
                database.delete("cache_video_category",
                        "category_id in (" + placeholders + ")", args);
                database.delete("cache_category",
                        "id in (" + placeholders + ")", args);
                database.setTransactionSuccessful();
            }
        } finally {
            database.endTransaction();
        }
        LocalCacheScanner.invalidateMetadata();
    }

    public static void assignVideo(String itemKey, long categoryId, String cover) {
        SQLiteDatabase database = getHelper().getWritableDatabase();
        database.beginTransaction();
        try {
            int sortOrder = categoryId == 0
                    ? nextVideoSortOrder(database, 0)
                    : nextCombinedSortOrder(database, categoryId);
            ContentValues relation = new ContentValues();
            relation.put("item_key", itemKey);
            relation.put("category_id", categoryId);
            relation.put("sort_order", sortOrder);
            relation.put("updated_at", System.currentTimeMillis());
            database.insertWithOnConflict("cache_video_category", null,
                    relation, SQLiteDatabase.CONFLICT_REPLACE);

            database.setTransactionSuccessful();
        } finally {
            database.endTransaction();
        }
        LocalCacheScanner.invalidateMetadata();
    }

    public static void removeVideo(String itemKey) {
        SQLiteDatabase database = getHelper().getWritableDatabase();
        int deleted = database.delete("cache_video_category", "item_key=?",
                new String[]{itemKey});
        if (deleted > 0)
            LocalCacheScanner.invalidateMetadata();
    }

    public static void updateCover(long categoryId, String cover) {
        SQLiteDatabase database = getHelper().getWritableDatabase();
        try {
            ContentValues values = new ContentValues();
            values.put("cover", cover == null ? "" : cover);
            database.update("cache_category", values, "id=?",
                    new String[]{String.valueOf(categoryId)});
        } finally {
        }
    }

    public static Map<String, Long> getAssignments() {
        HashMap<String, Long> assignments = new HashMap<>();
        SQLiteDatabase database = getHelper().getReadableDatabase();
        Cursor cursor = database.rawQuery(
                "select item_key,category_id from cache_video_category where category_id is not null",
                null);
        try {
            while (cursor.moveToNext())
                assignments.put(cursor.getString(0), cursor.getLong(1));
        } finally {
            cursor.close();
        }
        return assignments;
    }

    public static Map<String, Integer> getVideoOrder(long categoryId) {
        HashMap<String, Integer> order = new HashMap<>();
        SQLiteDatabase database = getHelper().getReadableDatabase();
        Cursor cursor = database.rawQuery(
                "select item_key,sort_order from cache_video_category " +
                        "where category_id=?",
                new String[]{String.valueOf(categoryId)});
        try {
            while (cursor.moveToNext())
                order.put(cursor.getString(0), cursor.getInt(1));
        } finally {
            cursor.close();
        }
        return order;
    }

    public static Map<Long, Map<String, Integer>> getVideoOrders() {
        HashMap<Long, Map<String, Integer>> result = new HashMap<>();
        SQLiteDatabase database = getHelper().getReadableDatabase();
        Cursor cursor = database.rawQuery(
                "select category_id,item_key,sort_order " +
                        "from cache_video_category where category_id is not null",
                null);
        try {
            while (cursor.moveToNext()) {
                long categoryId = cursor.getLong(0);
                Map<String, Integer> order = result.get(categoryId);
                if (order == null) {
                    order = new HashMap<>();
                    result.put(categoryId, order);
                }
                order.put(cursor.getString(1), cursor.getInt(2));
            }
        } finally {
            cursor.close();
        }
        return result;
    }

    public static void reorderCategories(List<Long> ids) {
        if (ids == null || ids.isEmpty()) return;
        SQLiteDatabase database = getHelper().getWritableDatabase();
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
        }
        LocalCacheScanner.invalidateMetadata();
    }

    public static int moveCategory(long categoryId, long parentId) {
        if (categoryId <= 0 || parentId < 0) return MOVE_RESULT_INVALID;
        SQLiteDatabase database = getHelper().getWritableDatabase();
        database.beginTransaction();
        int result;
        try {
            String categoryName = getCategoryName(database, categoryId);
            if (categoryName == null) {
                result = MOVE_RESULT_INVALID;
                return result;
            }
            if (parentId == categoryId) {
                result = MOVE_RESULT_CYCLE;
                return result;
            }
            if (parentId != 0) {
                if (!categoryExists(database, parentId)) {
                    result = MOVE_RESULT_INVALID;
                    return result;
                }
                ArrayList<Long> descendants =
                        collectCategoryTree(database, categoryId);
                if (descendants.contains(parentId)) {
                    result = MOVE_RESULT_CYCLE;
                    return result;
                }
            }
            if (hasSameNameSibling(database, categoryId, parentId,
                    categoryName)) {
                result = MOVE_RESULT_NAME_CONFLICT;
                return result;
            }
            ContentValues values = new ContentValues();
            values.put("parent_id", parentId);
            values.put("sort_order", parentId == 0
                    ? nextCategorySortOrder(database, 0)
                    : nextCombinedSortOrder(database, parentId));
            int updated = database.update("cache_category", values, "id=?",
                    new String[]{String.valueOf(categoryId)});
            if (updated <= 0) {
                result = MOVE_RESULT_INVALID;
                return result;
            }
            database.setTransactionSuccessful();
            result = MOVE_RESULT_MOVED;
        } catch (SQLiteException ignored) {
            result = MOVE_RESULT_NAME_CONFLICT;
        } finally {
            database.endTransaction();
        }
        if (result == MOVE_RESULT_MOVED)
            LocalCacheScanner.invalidateMetadata();
        return result;
    }

    public static void reorderItems(long containerId,
                                    List<String> rowKeys) {
        if (containerId <= 0 || rowKeys == null || rowKeys.isEmpty())
            return;
        SQLiteDatabase database = getHelper().getWritableDatabase();
        database.beginTransaction();
        try {
            for (int i = 0; i < rowKeys.size(); i++) {
                String key = rowKeys.get(i);
                if (key == null) continue;
                if (key.startsWith("category:")) {
                    long categoryId;
                    try {
                        categoryId = Long.parseLong(
                                key.substring("category:".length()));
                    } catch (NumberFormatException ignored) {
                        continue;
                    }
                    ContentValues values = new ContentValues();
                    values.put("sort_order", i);
                    database.update("cache_category", values,
                            "id=? and parent_id=?",
                            new String[]{String.valueOf(categoryId),
                                    String.valueOf(containerId)});
                } else if (key.startsWith("video:")) {
                    String itemKey = key.substring("video:".length());
                    ContentValues insert = new ContentValues();
                    insert.put("item_key", itemKey);
                    insert.put("category_id", containerId);
                    insert.put("sort_order", i);
                    insert.put("updated_at", System.currentTimeMillis());
                    database.insertWithOnConflict("cache_video_category",
                            null, insert, SQLiteDatabase.CONFLICT_IGNORE);

                    ContentValues update = new ContentValues();
                    update.put("sort_order", i);
                    update.put("updated_at", System.currentTimeMillis());
                    database.update("cache_video_category", update,
                            "item_key=? and category_id=?",
                            new String[]{itemKey,
                                    String.valueOf(containerId)});
                }
            }
            database.setTransactionSuccessful();
        } finally {
            database.endTransaction();
        }
        LocalCacheScanner.invalidateMetadata();
    }

    public static void reorderVideos(long categoryId, List<String> itemKeys) {
        if (itemKeys == null || itemKeys.isEmpty()) return;
        SQLiteDatabase database = getHelper().getWritableDatabase();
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
        }
        LocalCacheScanner.invalidateMetadata();
    }

    private static int nextCategorySortOrder(SQLiteDatabase database,
                                              long parentId) {
        Cursor cursor = database.rawQuery(
                "select coalesce(max(sort_order),-1)+1 from cache_category " +
                        "where parent_id=?",
                new String[]{String.valueOf(parentId)});
        try {
            return cursor.moveToFirst() ? cursor.getInt(0) : 0;
        } finally {
            cursor.close();
        }
    }

    private static int nextCombinedSortOrder(SQLiteDatabase database,
                                             long containerId) {
        int maxOrder = -1;
        Cursor categoryCursor = database.rawQuery(
                "select coalesce(max(sort_order),-1) from cache_category " +
                        "where parent_id=?",
                new String[]{String.valueOf(containerId)});
        try {
            if (categoryCursor.moveToFirst())
                maxOrder = Math.max(maxOrder, categoryCursor.getInt(0));
        } finally {
            categoryCursor.close();
        }
        Cursor videoCursor = database.rawQuery(
                "select coalesce(max(sort_order),-1) " +
                        "from cache_video_category where category_id=?",
                new String[]{String.valueOf(containerId)});
        try {
            if (videoCursor.moveToFirst())
                maxOrder = Math.max(maxOrder, videoCursor.getInt(0));
        } finally {
            videoCursor.close();
        }
        return maxOrder + 1;
    }

    private static String getCategoryName(SQLiteDatabase database,
                                          long categoryId) {
        Cursor cursor = database.rawQuery(
                "select name from cache_category where id=? limit 1",
                new String[]{String.valueOf(categoryId)});
        try {
            return cursor.moveToFirst() ? cursor.getString(0) : null;
        } finally {
            cursor.close();
        }
    }

    private static boolean categoryExists(SQLiteDatabase database,
                                          long categoryId) {
        Cursor cursor = database.rawQuery(
                "select 1 from cache_category where id=? limit 1",
                new String[]{String.valueOf(categoryId)});
        try {
            return cursor.moveToFirst();
        } finally {
            cursor.close();
        }
    }

    private static boolean hasSameNameSibling(SQLiteDatabase database,
                                              long categoryId,
                                              long parentId,
                                              String name) {
        Cursor cursor = database.rawQuery(
                "select 1 from cache_category " +
                        "where parent_id=? and name=? and id<>? limit 1",
                new String[]{String.valueOf(parentId), name,
                        String.valueOf(categoryId)});
        try {
            return cursor.moveToFirst();
        } finally {
            cursor.close();
        }
    }

    private static ArrayList<Long> collectCategoryTree(SQLiteDatabase database,
                                                       long rootId) {
        ArrayList<Long> result = new ArrayList<>();
        ArrayList<Long> queue = new ArrayList<>();
        queue.add(rootId);
        for (int i = 0; i < queue.size(); i++) {
            long id = queue.get(i);
            if (result.contains(id)) continue;
            result.add(id);
            Cursor cursor = database.rawQuery(
                    "select id from cache_category where parent_id=?",
                    new String[]{String.valueOf(id)});
            try {
                while (cursor.moveToNext()) queue.add(cursor.getLong(0));
            } finally {
                cursor.close();
            }
        }
        return result;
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
