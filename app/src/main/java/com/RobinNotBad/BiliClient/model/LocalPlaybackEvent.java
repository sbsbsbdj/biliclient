package com.RobinNotBad.BiliClient.model;

public class LocalPlaybackEvent {
    public String eventId = "";
    public long accountMid;
    public long aid;
    public long cid;
    public long startTs;
    public long positionSec;
    public long watchedMs;
    public String partTitle = "";
    public long videoDurationSec;
    public long maxPlayProgressSec;
    public boolean completed;
    public boolean clickReported;
    public boolean historyReported;
    public long createdAt;
    public long updatedAt;
    public int retryCount;
    public String lastError = "";
    public boolean active = true;
}
