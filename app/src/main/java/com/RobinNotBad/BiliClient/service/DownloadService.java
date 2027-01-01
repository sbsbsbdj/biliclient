package com.RobinNotBad.BiliClient.service;

import android.annotation.SuppressLint;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Build;
import android.os.IBinder;

import androidx.core.app.NotificationCompat;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.InstanceActivity;
import com.RobinNotBad.BiliClient.activity.video.local.DownloadListActivity;
import com.RobinNotBad.BiliClient.activity.video.local.LocalListActivity;
import com.RobinNotBad.BiliClient.api.PlayerApi;
import com.RobinNotBad.BiliClient.helper.sql.DownloadSqlHelper;
import com.RobinNotBad.BiliClient.model.DownloadSection;
import com.RobinNotBad.BiliClient.model.LocalCacheMetadata;
import com.RobinNotBad.BiliClient.model.PlayerData;
import com.RobinNotBad.BiliClient.model.SubtitleLink;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.FileUtil;
import com.RobinNotBad.BiliClient.util.GlideUtil;
import com.RobinNotBad.BiliClient.util.LocalCacheScanner;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;

import org.json.JSONException;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Timer;
import java.util.TimerTask;
import java.util.zip.Inflater;

import okhttp3.Response;
import okhttp3.ResponseBody;

public class DownloadService extends Service {
    public static volatile boolean started;
    public static volatile int exitCode;
    public static volatile float percent = -1;
    public static volatile String state;
    public static volatile DownloadSection section;

    private static final Object START_LOCK = new Object();
    private static volatile long firstDown = -1;
    private static volatile long deletionRequestedId = -1;

    private static final int NORMAL = 0;
    private static final int ERR_PAUSED = -5;
    private static final int ERR_UNKNOWN = -7;

    private final String NOTIFICATION_CHANNEL_ID = "biliterminal_download";
    private final int FOREGROUND_ID = 1027;

    private NotificationCompat.Builder statusBuilder;
    private NotificationCompat.Builder completionBuilder;
    private NotificationManager notifyManager;
    private Timer notifyTimer;
    private volatile boolean workerRunning;
    private int recoveredTasks;
    private long lastProgressSave;

    public DownloadService() {
    }

    @Override
    public void onCreate() {
        super.onCreate();
        notifyManager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(NOTIFICATION_CHANNEL_ID,
                    "哔哩终端下载服务", NotificationManager.IMPORTANCE_DEFAULT);
            channel.setDescription("哔哩终端下载服务");
            channel.setSound(null, null);
            channel.enableVibration(false);
            notifyManager.createNotificationChannel(channel);
        }

        Intent intent = new Intent(this, DownloadListActivity.class);
        @SuppressLint("UnspecifiedImmutableFlag")
        PendingIntent pendingIntent = PendingIntent.getActivity(this, 0, intent, 0);
        statusBuilder = new NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
                .setSmallIcon(R.mipmap.icon)
                .setContentTitle("正在下载")
                .setProgress(100, 0, true)
                .setContentIntent(pendingIntent)
                .setSound(null)
                .setVibrate(null)
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT);
        completionBuilder = new NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
                .setSmallIcon(R.mipmap.icon)
                .setContentTitle("下载状态")
                .setContentIntent(pendingIntent)
                .setOngoing(false)
                .setSound(null)
                .setVibrate(null)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent serviceIntent, int flags, int startId) {
        startForeground(FOREGROUND_ID, statusBuilder.build());
        if (workerRunning) return Service.START_STICKY;

        workerRunning = true;
        started = true;
        recoveredTasks = recoverInterruptedTasksForStartup();
        startNotifyProgress();
        new Thread(this::runQueue, "BiliDownloadWorker").start();
        return Service.START_STICKY;
    }

    private void runQueue() {
        String finalMessage = "全部下载完成";
        boolean paused = false;
        boolean deleted = false;
        try {
            while (started) {
                DownloadSection next = getFirst();
                if (next == null) {
                    Thread.sleep(150);
                    next = getFirst();
                    if (next == null) break;
                }
                section = next;
                try {
                    downloadSection(next);
                } catch (DownloadException e) {
                    saveFailure(next, e);
                    LocalCacheScanner.invalidateFiles();
                    if (deletionRequestedId == next.id) {
                        deleteRequestedTask(next);
                        deletionRequestedId = -1;
                        finalMessage = "下载任务已删除";
                        deleted = true;
                    } else {
                        finalMessage = (e.resumable ? "下载已暂停：" : "下载失败：")
                                + e.getMessage();
                    }
                    exitCode = e.resumable ? ERR_PAUSED : ERR_UNKNOWN;
                    paused = e.resumable;
                    break;
                }
                section = null;
            }

            if (!paused && started && recoveredTasks == 0) {
                exitCode = NORMAL;
                firstDown = -1;
            } else if (recoveredTasks > 0) {
                exitCode = ERR_PAUSED;
                finalMessage = "下载已暂停，可进入下载列表继续";
            }
        } catch (Exception e) {
            exitCode = ERR_UNKNOWN;
            finalMessage = "下载失败：" + readableError(e);
            Logu.e("下载异常", readableError(e));
            if (section != null) {
                saveFailure(section, new DownloadException(finalMessage, e, false));
                LocalCacheScanner.invalidateFiles();
            }
            section = null;
        } finally {
            workerRunning = false;
            started = false;
            percent = -1;
            state = null;
            section = null;
            refreshDownloadList();
            if (deleted) {
                completionBuilder.setContentText(finalMessage);
                notifyManager.notify(2, completionBuilder.build());
            } else {
                notifyExit(finalMessage);
            }
            stopForeground(false);
            stopSelf();
        }
    }

    private void downloadSection(DownloadSection task) throws DownloadException {
        setState(task.id, "downloading");
        saveError(task.id, "");
        setStage(task.id, "准备下载", task.downloadedBytes, task.totalBytes);
        refreshDownloadList();

        File folder = task.getPath();
        if (!folder.exists() && !folder.mkdirs())
            throw new DownloadException("无法创建缓存目录，请检查存储空间和目录权限", false);

        File marker = new File(folder, ".DOWNLOADING");
        try {
            if (!marker.exists() && !marker.createNewFile())
                throw new DownloadException("无法写入缓存目录", false);

            ResolvedUrls urls = resolveUrls(task);
            downloadOptionalFile(task, task.url_cover,
                    new File(task.type.equals("video_multi")
                            ? folder.getParentFile() : folder, "cover.png"),
                    "下载封面");

            if (!task.isAudioOnly()) {
                downloadSubtitles(task, folder);
                downloadDanmaku(task, urls.danmaku, new File(folder, "danmaku.xml"));
            }

            File mediaFile = new File(folder,
                    task.isAudioOnly() ? "audio.m4a" : "video.mp4");
            downloadMediaWithRetries(task, mediaFile);
            writeMetadata(task, folder);

            if (!marker.delete())
                Logu.w("下载", "临时标记删除失败：" + marker);
            notifyCompletion("下载完成：" + task.name_short, (int) task.id);
            deleteSection(task.id);
            refreshLocalList();
        } catch (DownloadException e) {
            throw e;
        } catch (Exception e) {
            throw new DownloadException("写入缓存文件失败：" + readableError(e), e, false);
        }
    }

    private void writeMetadata(DownloadSection task, File folder) {
        try {
            LocalCacheMetadata metadata = new LocalCacheMetadata();
            metadata.aid = task.aid;
            metadata.cid = task.cid;
            metadata.title = task.title;
            metadata.partTitle = task.child == null || task.child.isEmpty()
                    ? task.title : task.child;
            metadata.downloadType = task.downloadType;
            metadata.write(folder);
        } catch (Exception e) {
            Logu.w("下载", "缓存元数据写入失败，播放不受影响：" + readableError(e));
        }
    }

    private void downloadMediaWithRetries(DownloadSection task, File mediaFile)
            throws DownloadException {
        DownloadException lastError = null;
        for (int attempt = 0; attempt < 3 && started; attempt++) {
            try {
                if (attempt > 0) {
                    setStage(task.id, "正在刷新下载地址", mediaFile.length(), task.totalBytes);
                    Thread.sleep(attempt * 1200L);
                }
                ResolvedUrls urls = resolveUrls(task);
                String mediaUrl = task.isAudioOnly() ? urls.audio : urls.video;
                if (mediaUrl == null || mediaUrl.isEmpty())
                    throw new DownloadException("未能获取可用的视频地址，可稍后继续", true);

                setStage(task.id, task.isAudioOnly() ? "下载音频" : "下载视频",
                        mediaFile.length(), task.totalBytes);
                downloadResumableFile(task, mediaUrl, mediaFile);
                return;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new DownloadException("下载已暂停", true);
            } catch (DownloadException e) {
                lastError = e;
                if (!e.resumable || !started) throw e;
            }
        }
        if (!started) throw new DownloadException("下载已暂停", true);
        if (lastError != null) throw lastError;
        throw new DownloadException("下载连续中断，已保留进度，可继续", true);
    }

    private ResolvedUrls resolveUrls(DownloadSection task) throws DownloadException {
        try {
            PlayerData data = task.toPlayerData();
            if (task.isAudioOnly()) PlayerApi.getVideoDash(data);
            else PlayerApi.getVideo(data, true);
            ResolvedUrls urls = new ResolvedUrls();
            urls.video = data.videoUrl;
            urls.audio = data.audioUrl;
            urls.danmaku = data.danmakuUrl;
            return urls;
        } catch (JSONException e) {
            throw new DownloadException("播放地址格式解析失败，可稍后继续", e, true);
        } catch (IOException e) {
            throw new DownloadException("获取播放地址失败，请检查网络后继续", e, true);
        }
    }

    private void downloadResumableFile(DownloadSection task, String url, File file)
            throws DownloadException {
        long existing = file.isFile() ? file.length() : 0;
        ArrayList<String> headers = new ArrayList<>(NetWorkUtil.webHeaders);
        if (existing > 0) {
            headers.add("Range");
            headers.add("bytes=" + existing + "-");
        }

        Response response = null;
        InputStream input = null;
        FileOutputStream output = null;
        try {
            response = NetWorkUtil.get(url, headers);
            int responseCode = response.code();
            boolean append = existing > 0 && responseCode == 206;
            if (existing > 0 && responseCode == 416) {
                long total = parseContentRangeTotal(
                        response.header("Content-Range", ""));
                if (total > 0 && existing == total) {
                    saveStage(task.id, task.isAudioOnly() ? "音频下载完成" : "视频下载完成",
                            total, total);
                    return;
                }
                if (file.exists() && !file.delete())
                    throw new DownloadException("无法重置无效的续传文件", false);
                throw new DownloadException(httpError(416), true);
            } else if (existing > 0 && responseCode == 200) {
                existing = 0;
                append = false;
            } else if (append) {
                long rangeStart = parseContentRangeStart(
                        response.header("Content-Range", ""));
                if (rangeStart >= 0 && rangeStart != existing) {
                    if (!file.delete())
                        throw new DownloadException("无法重置续传位置", false);
                    throw new DownloadException("续传位置校验失败，正在重新开始", true);
                }
            }

            if (!isSuccessful(responseCode))
                throw new DownloadException(httpError(responseCode), true);

            ResponseBody body = response.body();
            if (body == null)
                throw new DownloadException("下载地址没有返回文件内容", true);
            long bodyLength = body.contentLength();
            long total = bodyLength >= 0 ? existing + bodyLength : task.totalBytes;
            input = body.byteStream();
            output = new FileOutputStream(file, append);

            byte[] bytes = new byte[16 * 1024];
            int length;
            long downloaded = existing;
            long lastSave = 0;
            while ((length = input.read(bytes)) != -1) {
                if (!started) throw new DownloadException("下载已暂停", true);
                output.write(bytes, 0, length);
                downloaded += length;
                long now = System.currentTimeMillis();
                if (now - lastSave >= 700) {
                    saveStage(task.id,
                            task.isAudioOnly() ? "下载音频" : "下载视频",
                            downloaded, total);
                    lastSave = now;
                }
            }
            output.getFD().sync();
            downloaded = file.length();
            if (total > 0 && downloaded != total)
                throw new DownloadException(
                        "文件下载不完整，已保留进度：" + downloaded + "/" + total, true);
            saveStage(task.id, task.isAudioOnly() ? "音频下载完成" : "视频下载完成",
                    downloaded, downloaded > 0 ? downloaded : total);
        } catch (DownloadException e) {
            throw e;
        } catch (IOException e) {
            throw new DownloadException("网络或文件写入中断：" + readableError(e), e, true);
        } finally {
            closeQuietly(input);
            closeQuietly(output);
            if (response != null) response.close();
        }
    }

    private void downloadOptionalFile(DownloadSection task, String url, File file,
                                      String stage) {
        if (url == null || url.isEmpty() || (file.isFile() && file.length() > 0)) return;
        File partial = new File(file.getPath() + ".partial");
        for (int attempt = 0; attempt < 2 && started; attempt++) {
            setStage(task.id, stage, 0, 0);
            try {
                downloadWholeFile(url, partial);
                if (!partial.renameTo(file))
                    throw new DownloadException("文件保存失败", true);
                return;
            } catch (DownloadException e) {
                if (!e.resumable || attempt == 1)
                    Logu.w("下载", stage + "失败，已跳过：" + e.getMessage());
            }
        }
        partial.delete();
    }

    private void downloadDanmaku(DownloadSection task, String url, File file) {
        File existing = new File(file.getPath() + ".partial");
        if (file.isFile() && file.length() > 0) return;
        if (url == null || url.isEmpty()) return;
        setStage(task.id, "下载弹幕", 0, 0);
        for (int attempt = 0; attempt < 2 && started; attempt++) {
            Response response = null;
            FileOutputStream output = null;
            try {
                response = NetWorkUtil.get(url, NetWorkUtil.webHeaders);
                if (!isSuccessful(response.code()))
                    throw new IOException(httpError(response.code()));
                ResponseBody body = response.body();
                if (body == null) throw new IOException("下载内容为空");
                byte[] xml = decompress(body.bytes());
                output = new FileOutputStream(existing, false);
                output.write(xml);
                output.getFD().sync();
                closeQuietly(output);
                output = null;
                if (!existing.renameTo(file)) throw new IOException("弹幕文件保存失败");
                return;
            } catch (Exception e) {
                Logu.w("下载", "弹幕下载失败，已跳过：" + readableError(e));
            } finally {
                closeQuietly(output);
                if (response != null) response.close();
            }
        }
        existing.delete();
    }

    private void downloadWholeFile(String url, File file) throws DownloadException {
        Response response = null;
        InputStream input = null;
        FileOutputStream output = null;
        try {
            response = NetWorkUtil.get(url, NetWorkUtil.webHeaders);
            if (!isSuccessful(response.code()))
                throw new DownloadException(httpError(response.code()), true);
            ResponseBody body = response.body();
            if (body == null) throw new DownloadException("下载内容为空", true);
            input = body.byteStream();
            output = new FileOutputStream(file, false);
            byte[] bytes = new byte[16 * 1024];
            int length;
            while ((length = input.read(bytes)) != -1) {
                if (!started) throw new DownloadException("下载已暂停", true);
                output.write(bytes, 0, length);
            }
            output.getFD().sync();
        } catch (DownloadException e) {
            throw e;
        } catch (IOException e) {
            throw new DownloadException("网络中断：" + readableError(e), e, true);
        } finally {
            closeQuietly(input);
            closeQuietly(output);
            if (response != null) response.close();
        }
    }

    private void downloadSubtitles(DownloadSection task, File folder) {
        if (!started) return;
        try {
            setStage(task.id, "下载字幕", 0, 0);
            SubtitleLink[] links = PlayerApi.getSubtitleLinks(task.aid, task.cid);
            if (links.length <= 1) return;
            File subtitleFolder = new File(folder, "subtitles");
            if (!subtitleFolder.exists() && !subtitleFolder.mkdirs()) return;
            for (SubtitleLink link : links) {
                if (link.id == -1) continue;
                File subtitle = new File(subtitleFolder, link.lang + ".json");
                if (!subtitle.isFile() || subtitle.length() == 0) {
                    File partial = new File(subtitle.getPath() + ".partial");
                    downloadWholeFile(link.url, partial);
                    if (!partial.renameTo(subtitle)) {
                        partial.delete();
                        throw new IOException("字幕文件保存失败");
                    }
                }
            }
        } catch (Exception e) {
            Logu.w("下载", "字幕下载失败，已跳过：" + readableError(e));
        }
    }

    private void saveFailure(DownloadSection task, DownloadException error) {
        String message = error.getMessage() == null ? "未知下载错误" : error.getMessage();
        setState(task.id, error.resumable ? "paused" : "error");
        saveError(task.id, message);
        percent = task.getProgress();
        state = error.resumable ? "已暂停，可继续" : "下载失败";
        refreshDownloadList();
    }

    private void setStage(long id, String stage, long downloaded, long total) {
        state = stage;
        if (total > 0) percent = Math.max(0f, Math.min(1f, (float) downloaded / total));
        else percent = -1;
        long now = System.currentTimeMillis();
        if (now - lastProgressSave < 500 && (total <= 0 || downloaded != total)) return;
        lastProgressSave = now;
        saveStage(id, stage, downloaded, total);
    }

    private void saveStage(long id, String stage, long downloaded, long total) {
        if (section != null && section.id == id) {
            section.progressStage = stage;
            section.downloadedBytes = downloaded;
            section.totalBytes = total;
            section.updatedAt = System.currentTimeMillis();
        }
        state = stage;
        if (total > 0) percent = Math.max(0f, Math.min(1f, (float) downloaded / total));
        SQLiteDatabase database = null;
        try {
            database = new DownloadSqlHelper(BiliTerminal.context).getWritableDatabase();
            database.execSQL("update download set progress_stage=?,downloaded_bytes=?," +
                            "total_bytes=?,updated_at=? where id=?",
                    new Object[]{stage, downloaded, total,
                            System.currentTimeMillis(), id});
        } catch (Exception e) {
            Logu.w("下载", "保存下载进度失败：" + readableError(e));
        } finally {
            if (database != null) database.close();
        }
    }

    private void saveError(long id, String reason) {
        SQLiteDatabase database = null;
        try {
            database = new DownloadSqlHelper(BiliTerminal.context).getWritableDatabase();
            database.execSQL("update download set error_reason=?,updated_at=? where id=?",
                    new Object[]{reason, System.currentTimeMillis(), id});
        } finally {
            if (database != null) database.close();
        }
    }

    private void startNotifyProgress() {
        if (notifyTimer != null) notifyTimer.cancel();
        notifyTimer = new Timer();
        notifyTimer.schedule(new TimerTask() {
            @Override
            public void run() {
                DownloadSection active = section;
                if (active == null) return;
                String stage = state == null ? "正在下载" : state;
                statusBuilder.setContentText(stage + "：" + active.name_short);
                if (percent >= 0)
                    statusBuilder.setProgress(100, (int) (percent * 100), false);
                else statusBuilder.setProgress(0, 0, true);
                notifyManager.notify(FOREGROUND_ID, statusBuilder.build());
            }
        }, 500, 500);
    }

    private void notifyExit(String content) {
        completionBuilder.setContentTitle("下载状态")
                .setContentText(content)
                .setProgress(0, 0, false);
        notifyManager.notify(2, completionBuilder.build());
        MsgUtil.showMsgLong(content);
    }

    private void notifyCompletion(String content, int id) {
        completionBuilder.setContentText(content);
        notifyManager.notify(id % 100 + 100, completionBuilder.build());
    }

    private void refreshDownloadList() {
        if (DownloadListActivity.weakRef != null && DownloadListActivity.weakRef.get() != null)
            DownloadListActivity.weakRef.get().refreshList(true);
    }

    private void refreshLocalList() {
        LocalCacheScanner.invalidateFiles();
        InstanceActivity instance = BiliTerminal.getInstanceActivityOnTop();
        if (instance instanceof LocalListActivity && !instance.isDestroyed())
            ((LocalListActivity) instance).onCacheDataChanged();
    }

    @Override
    public void onDestroy() {
        started = false;
        if (notifyTimer != null) notifyTimer.cancel();
        notifyTimer = null;
        DownloadSection active = section;
        if (active != null) {
            saveStage(active.id, "已暂停，可继续",
                    active.downloadedBytes, active.totalBytes);
            setState(active.id, "paused");
            saveError(active.id, "应用或系统结束后台下载，进度已保留");
            LocalCacheScanner.invalidateFiles();
        }
        section = null;
        percent = -1;
        state = null;
        workerRunning = false;
        refreshDownloadList();
        super.onDestroy();
    }

    public static void recoverInterruptedTasks() {
        if (started) return;
        recoverInterruptedTasksForStartup();
    }

    private static int recoverInterruptedTasksForStartup() {
        SQLiteDatabase database = null;
        try {
            database = new DownloadSqlHelper(BiliTerminal.context).getWritableDatabase();
            android.content.ContentValues values = new android.content.ContentValues();
            values.put("state", "paused");
            values.put("error_reason", "下载服务曾中断，进度已保留，可继续");
            values.put("updated_at", System.currentTimeMillis());
            return database.update("download", values, "state='downloading'", null);
        } finally {
            if (database != null) database.close();
        }
    }

    public static DownloadSection getFirst() {
        Cursor cursor = null;
        SQLiteDatabase database = null;
        try {
            database = new DownloadSqlHelper(BiliTerminal.context).getReadableDatabase();
            if (firstDown >= 0) {
                cursor = database.rawQuery("select * from download where id=? limit 1",
                        new String[]{String.valueOf(firstDown)});
            }
            firstDown = -1;
            if (cursor == null)
                cursor = database.rawQuery(
                        "select * from download where state='none' order by id limit 1", null);
            if (cursor.getCount() == 0) return null;
            cursor.moveToFirst();
            return new DownloadSection(cursor);
        } catch (Exception e) {
            MsgUtil.err(e);
            return null;
        } finally {
            if (cursor != null) cursor.close();
            if (database != null) database.close();
        }
    }

    public static ArrayList<DownloadSection> getAll() {
        Cursor cursor = null;
        SQLiteDatabase database = null;
        try {
            database = new DownloadSqlHelper(BiliTerminal.context).getReadableDatabase();
            cursor = database.rawQuery("select * from download order by id", null);
            ArrayList<DownloadSection> list = new ArrayList<>();
            while (cursor.moveToNext()) list.add(new DownloadSection(cursor));
            return list;
        } catch (Exception e) {
            MsgUtil.err(e);
            return new ArrayList<>();
        } finally {
            if (cursor != null) cursor.close();
            if (database != null) database.close();
        }
    }

    public static void deleteSection(long id) {
        SQLiteDatabase database = null;
        try {
            database = new DownloadSqlHelper(BiliTerminal.context).getWritableDatabase();
            database.execSQL("delete from download where id=?", new Object[]{id});
        } catch (Exception e) {
            MsgUtil.err(e);
        } finally {
            if (database != null) database.close();
        }
    }

    public static boolean requestDelete(DownloadSection task) {
        if (task == null) return false;
        if (section != null && section.id == task.id && started) {
            deletionRequestedId = task.id;
            started = false;
            MsgUtil.showMsg("正在取消下载并清理文件");
            return true;
        }
        File folder = task.getPath();
        if (folder != null && folder.exists()) FileUtil.deleteFolder(folder);
        LocalCacheScanner.invalidateFiles();
        deleteSection(task.id);
        return false;
    }

    private static void deleteRequestedTask(DownloadSection task) {
        File folder = task.getPath();
        if (folder != null && folder.exists()) FileUtil.deleteFolder(folder);
        LocalCacheScanner.invalidateFiles();
        deleteSection(task.id);
    }

    public static void setState(long id, String newState) {
        SQLiteDatabase database = null;
        try {
            database = new DownloadSqlHelper(BiliTerminal.context).getWritableDatabase();
            database.execSQL("update download set state=?,updated_at=? where id=?",
                    new Object[]{newState, System.currentTimeMillis(), id});
        } catch (Exception e) {
            MsgUtil.err(e);
        } finally {
            if (database != null) database.close();
        }
    }

    public static void startDownload(String title, long aid, long cid, String cover,
                                     int qn, String downloadType, String audioUrl) {
        enqueue("video_single", title, "", aid, cid, cover, qn, downloadType, audioUrl);
    }

    public static void startDownload(String parent, String child, long aid, long cid,
                                     String cover, int qn, String downloadType,
                                     String audioUrl) {
        enqueue("video_multi", parent, child, aid, cid, cover, qn, downloadType, audioUrl);
    }

    private static void enqueue(String type, String title, String child, long aid, long cid,
                                String cover, int qn, String downloadType, String audioUrl) {
        CenterThreadPool.run(() -> {
            SQLiteDatabase database = null;
            Cursor cursor = null;
            try {
                database = new DownloadSqlHelper(BiliTerminal.context).getWritableDatabase();
                cursor = database.rawQuery("select * from download where aid=? and cid=?",
                        new String[]{String.valueOf(aid), String.valueOf(cid)});
                if (cursor.getCount() > 0) {
                    MsgUtil.showMsg("该视频已在下载队列中");
                    return;
                }
                database.execSQL("insert into download(type,state,aid,cid,qn,title,child," +
                                "cover,download_type,audio_url,downloaded_bytes,total_bytes," +
                                "progress_stage,error_reason,updated_at) " +
                                "values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                        new Object[]{type, "none", aid, cid, qn, title, child,
                                GlideUtil.url(cover), downloadType, audioUrl,
                                0L, 0L, "等待下载", "", System.currentTimeMillis()});
                File folder = FileUtil.getVideoDownloadPath(title,
                        child.isEmpty() ? null : child);
                if (!folder.exists() && !folder.mkdirs())
                    throw new IOException("无法创建缓存目录");
                File marker = new File(folder, ".DOWNLOADING");
                if (!marker.exists()) marker.createNewFile();
                LocalCacheScanner.invalidateFiles();
                MsgUtil.showMsg("audio_only".equals(downloadType)
                        ? "已添加音频下载" : "已添加下载");
                start(-1);
            } catch (Exception e) {
                MsgUtil.err(e);
            } finally {
                if (cursor != null) cursor.close();
                if (database != null) database.close();
            }
        });
    }

    public static void start(long first) {
        synchronized (START_LOCK) {
            if (started) {
                if (first >= 0) firstDown = first;
                return;
            }
            started = true;
            firstDown = first;
            Context context = BiliTerminal.context;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                context.startForegroundService(new Intent(context, DownloadService.class));
            else
                context.startService(new Intent(context, DownloadService.class));
        }
    }

    public static byte[] decompress(byte[] data) {
        ByteArrayOutputStream output = new ByteArrayOutputStream(data.length);
        Inflater inflater = new Inflater(true);
        try {
            inflater.setInput(data);
            byte[] buffer = new byte[2048];
            while (!inflater.finished()) {
                int count = inflater.inflate(buffer);
                if (count == 0 && inflater.needsInput()) break;
                output.write(buffer, 0, count);
            }
            return output.toByteArray();
        } catch (Exception e) {
            return data;
        } finally {
            inflater.end();
            closeQuietly(output);
        }
    }

    private static boolean isSuccessful(int code) {
        return code >= 200 && code < 300;
    }

    private static String httpError(int code) {
        if (code == 401 || code == 403)
            return "下载地址已过期，正在重新获取";
        if (code == 404 || code == 410)
            return "下载文件已失效，正在重新获取地址";
        if (code == 416)
            return "续传位置与服务器文件不一致，正在重新校验";
        return "服务器返回错误（HTTP " + code + "），可稍后继续";
    }

    private static long parseContentRangeTotal(String value) {
        if (value == null) return -1;
        int slash = value.lastIndexOf('/');
        if (slash == -1) return -1;
        try {
            return Long.parseLong(value.substring(slash + 1));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static long parseContentRangeStart(String value) {
        if (value == null || !value.startsWith("bytes ")) return -1;
        int dash = value.indexOf('-', 6);
        if (dash == -1) return -1;
        try {
            return Long.parseLong(value.substring(6, dash));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static String readableError(Throwable error) {
        String message = error.getMessage();
        return message == null || message.isEmpty()
                ? error.getClass().getSimpleName() : message;
    }

    private static void closeQuietly(java.io.Closeable closeable) {
        if (closeable == null) return;
        try {
            closeable.close();
        } catch (IOException ignored) {
        }
    }

    private static class ResolvedUrls {
        String video;
        String audio;
        String danmaku;
    }

    private static class DownloadException extends IOException {
        final boolean resumable;

        DownloadException(String message, boolean resumable) {
            super(message);
            this.resumable = resumable;
        }

        DownloadException(String message, Throwable cause, boolean resumable) {
            super(message, cause);
            this.resumable = resumable;
        }
    }
}
