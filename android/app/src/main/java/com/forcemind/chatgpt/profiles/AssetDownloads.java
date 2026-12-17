package com.forcemind.chatgpt.profiles;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.webkit.WebView;
import android.webkit.URLUtil;
import android.widget.Toast;
import java.io.File;
import java.io.FileInputStream;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import org.json.JSONObject;

/** Account and route remain captured while the user switches tabs/windows. */
final class AssetDownloads {
    private final Context context;
    private final NetworkSession network;
    private final TransferTracker tracker;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService publish = Executors.newSingleThreadExecutor();
    private final ConcurrentHashMap<String, NetworkSession.FileJob> owned = new ConcurrentHashMap<>();
    private volatile boolean closed;

    AssetDownloads(Context context) {
        this.context = context.getApplicationContext();
        network = BrowserMemory.get(context).network();
        tracker = TransferTracker.get(context);
    }

    void start(WebView web, String accountId, String accountName, String url, String agent, String disposition, String mime) {
        start(web, accountId, accountName, url, agent, disposition, mime, null);
    }

    void start(WebView web, String accountId, String accountName, String url, String agent, String disposition,
               String mime, AssetOrigin origin) {
        if (closed || !NavigationPolicy.https(url)) { notice("当前链接暂不支持归档"); return; }
        final NetworkSession.FileJob job;
        try { job = network.begin(web, accountId); }
        catch (Exception failure) { notice(failure.getMessage()); return; }
        owned.put(job.id, job);
        String name = URLUtil.guessFileName(url, disposition, mime);
        TransferTracker.Task task = tracker.begin(accountId, job.id, name, -1, origin, job::cancel);
        notice(accountName + " · 正在下载到资产库…");
        NetworkDownload.start(context, network, job, url, agent, task, (file, error) -> {
            if (file == null) {
                tracker.finish(task, null, closed || !job.valid(), error);
                finish(job);
                notice(error);
                return;
            }
            try {
                publish.execute(() -> {
                    JSONObject asset = null;
                    try (FileInputStream input = new FileInputStream(file)) {
                        if (closed || !job.publishAllowed()) throw new java.io.IOException("任务已失效");
                        asset = new AssetLedger(context.getFilesDir(), accountId).importCopy(input, name, mime, "download",
                                null, () -> !closed && job.valid(), origin);
                    } catch (Exception failure) { /* Only terminal state, never URLs/cookies. */ }
                    finally { clean(file); }
                    JSONObject saved = asset;
                    main.post(() -> {
                        tracker.finish(task, saved, closed || !job.valid(), "归档失败，已有文件保留");
                        if (job.valid()) notice(saved != null ? accountName + " · 文件已归档" : "归档失败，已有文件保留");
                        finish(job);
                    });
                });
            } catch (RejectedExecutionException stopped) {
                clean(file);
                job.cancel();
                tracker.finish(task, null, true, "文件归档已中断");
                finish(job);
            }
        });
    }

    private static void clean(File file) {
        if (file.exists() && !file.delete()) android.util.Log.w("StudioNetwork", "Owned asset staging cleanup failed");
    }

    private void finish(NetworkSession.FileJob job) {
        owned.remove(job.id);
        job.finish();
    }

    void cancel(String accountId) {
        for (NetworkSession.FileJob job : owned.values()) if (job.account.equals(accountId)) job.cancel();
    }

    void close() {
        closed = true;
        for (NetworkSession.FileJob job : owned.values()) job.cancel();
        publish.shutdown();
    }

    private void notice(String message) {
        main.post(() -> {
            if (!closed && message != null) Toast.makeText(context, message, Toast.LENGTH_LONG).show();
        });
    }
}
