package com.RobinNotBad.BiliClient.model;

public class CacheCategory {
    public long id;
    public long parentId;
    public String name;
    public String cover;
    public int videoCount;
    public int sortOrder;

    public CacheCategory(long id, String name) {
        this.id = id;
        this.name = name;
    }
}
