package com.forcemind.chatgpt.profiles;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;
import org.json.JSONObject;

/** The main-process owner of account-scoped download progress and controls. */
final class TransferTracker {
    private static TransferTracker singleton;
    static synchronized TransferTracker get(Context context) {
        if (singleton == null) singleton = new TransferTracker(context.getApplicationContext());
        return singleton;
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final TransferHistory history;
    private final Map<String, Map<String, Task>> running = new HashMap<>();
    private final Map<String, Map<String, TransferTask>> completed = new HashMap<>();
    private final Map<String, List<Runnable>> listeners = new HashMap<>();
    private final Set<String> loading = new HashSet<>(), unreadable = new HashSet<>();
    private final Map<String, Long> savedAt = new HashMap<>();
    private final Set<String> pendingSave = new HashSet<>();

    private TransferTracker(Context context) { history = new TransferHistory(context); }

    List<TransferTask> list(String accountId) {
        load(accountId);
        Map<String, TransferTask> results = new HashMap<>(completed.getOrDefault(accountId, Collections.emptyMap()));
        for (Task task : running.getOrDefault(accountId, Collections.emptyMap()).values()) results.put(task.id, task.snapshot());
        List<TransferTask> tasks = new ArrayList<>(results.values());
        tasks.sort(Comparator.comparingLong((TransferTask t) -> t.createdAt).reversed().thenComparing(t -> t.id));
        return tasks;
    }

    boolean loading(String accountId) { load(accountId); return loading.contains(accountId); }

    Runnable subscribe(String accountId, Runnable listener) {
        load(accountId);
        listeners.computeIfAbsent(accountId, unused -> new ArrayList<>()).add(listener);
        return () -> {
            List<Runnable> group = listeners.get(accountId);
            if (group != null) {
                group.remove(listener);
                if (group.isEmpty()) listeners.remove(accountId);
            }
        };
    }

    boolean pause(String accountId, String id) {
        Task task = running.getOrDefault(accountId, Collections.emptyMap()).get(id);
        if (task == null || !task.pause()) return false;
        changed(accountId, true);
        return true;
    }

    boolean resume(String accountId, String id) {
        Task task = running.getOrDefault(accountId, Collections.emptyMap()).get(id);
        if (task == null || !task.resume()) return false;
        changed(accountId, true);
        return true;
    }

    boolean cancelTransfer(String accountId, String id) {
        Task task = running.getOrDefault(accountId, Collections.emptyMap()).get(id);
        if (task == null || !task.requestCancel()) return false;
        changed(accountId, true);
        task.cancel.run();
        return true;
    }

    Task begin(String accountId, String id, String name, long expected, AssetOrigin origin, Runnable cancel) {
        WorkspaceState.profile(accountId);
        WorkspaceState.profile(id);
        Task task = new Task(accountId, id, name, expected, origin, cancel);
        running.computeIfAbsent(accountId, unused -> new HashMap<>()).put(id, task);
        load(accountId);
        changed(accountId, true);
        return task;
    }

    void finish(Task task, JSONObject asset, boolean interrupted, String error) {
        if (task == null) return;
        Map<String, Task> group = running.get(task.accountId);
        if (group == null || group.remove(task.id) != task) return;
        if (group.isEmpty()) running.remove(task.accountId);
        Map<String, TransferTask> records = completed.computeIfAbsent(task.accountId, unused -> new HashMap<>());
        records.put(task.id, task.terminal(asset, interrupted, error));
        prune(records);
        changed(task.accountId, true);
    }

    private static void prune(Map<String, TransferTask> entries) {
        if (entries.size() <= TransferHistory.LIMIT) return;
        List<TransferTask> ordered = new ArrayList<>(entries.values());
        ordered.sort(Comparator.comparingLong((TransferTask t) -> t.createdAt).reversed().thenComparing(t -> t.id));
        for (int i = TransferHistory.LIMIT; i < ordered.size(); i++) entries.remove(ordered.get(i).id);
    }

    private void load(String accountId) {
        WorkspaceState.profile(accountId);
        if (completed.containsKey(accountId) || !loading.add(accountId)) return;
        io.execute(() -> {
            List<TransferTask> saved = null;
            try { saved = history.read(accountId); }
            catch (Exception invalid) { android.util.Log.w("StudioAssets", "Download history could not be read"); }
            List<TransferTask> result = saved;
            main.post(() -> {
                Map<String, TransferTask> rows = completed.computeIfAbsent(accountId, unused -> new HashMap<>());
                if (result == null) unreadable.add(accountId);
                else for (TransferTask task : result) rows.putIfAbsent(task.id, task);
                prune(rows);
                loading.remove(accountId);
                changed(accountId, true);
            });
        });
    }

    private void changed(String accountId, boolean immediate) {
        List<Runnable> observers = listeners.get(accountId);
        if (observers != null) for (Runnable listener : new ArrayList<>(observers)) listener.run();
        if (loading.contains(accountId) || unreadable.contains(accountId)) return;
        if (immediate || SystemClock.elapsedRealtime() - savedAt.getOrDefault(accountId, 0L) >= 2000) {
            save(accountId);
        } else if (pendingSave.add(accountId)) {
            main.postDelayed(() -> {
                pendingSave.remove(accountId);
                if (SystemClock.elapsedRealtime() - savedAt.getOrDefault(accountId, 0L) >= 1900) save(accountId);
            }, 2000);
        }
    }

    private void save(String accountId) {
        savedAt.put(accountId, SystemClock.elapsedRealtime());
        List<TransferTask> tasks = list(accountId);
        io.execute(() -> {
            try { history.write(accountId, tasks); }
            catch (Exception unavailable) { android.util.Log.w("StudioAssets", "Download history could not be saved"); }
        });
    }

    final class Task {
        final String accountId, id, name;
        final long created = System.currentTimeMillis();
        final AssetOrigin origin;
        private final Runnable cancel;
        private long received, total, lastNotice = -1000;
        private boolean paused, cancelled, processing;

        Task(String accountId, String id, String name, long expected, AssetOrigin origin, Runnable cancel) {
            this.accountId = accountId;
            this.id = id;
            this.name = AssetLedger.filename(name);
            total = expected >= 0 && expected <= AssetLedger.MAX_FILE ? expected : -1;
            this.origin = origin;
            this.cancel = cancel;
        }

        synchronized void progress(long received, long total) {
            this.received = received;
            this.total = total;
            long now = SystemClock.elapsedRealtime();
            if (now - lastNotice >= 250) {
                lastNotice = now;
                notifyChanged();
            }
        }

        private void notifyChanged() {
            main.post(() -> {
                if (running.getOrDefault(accountId, Collections.emptyMap()).get(id) == this) changed(accountId, false);
            });
        }

        /** Pause retains this one open stream and its owner. Account revocation still aborts the read. */
        void awaitReadable(BooleanSupplier valid) throws IOException {
            while (true) {
                synchronized (this) {
                    if (cancelled || Thread.currentThread().isInterrupted()) throw new InterruptedIOException("下载已取消");
                    if (!paused) return;
                    try { wait(500); }
                    catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new InterruptedIOException("下载已中断");
                    }
                }
                if (!valid.getAsBoolean()) throw new IOException("文件任务已失效");
            }
        }

        synchronized void processing(long size) throws IOException {
            if (cancelled) throw new InterruptedIOException("下载已取消");
            received = size;
            if (total < 0) total = size;
            paused = false;
            processing = true;
            notifyChanged();
        }

        private synchronized boolean pause() {
            if (cancelled || processing || paused || received <= 0 || (total > 0 && received >= total)) return false;
            paused = true;
            return true;
        }

        private synchronized boolean resume() {
            if (!paused || cancelled || processing) return false;
            paused = false;
            notifyAll();
            return true;
        }

        private synchronized boolean requestCancel() {
            if (cancelled || processing) return false;
            cancelled = true;
            paused = false;
            notifyAll();
            return true;
        }

        synchronized TransferTask snapshot() {
            String status = cancelled ? TransferTask.CANCELLED : processing ? TransferTask.PROCESSING
                    : paused ? TransferTask.PAUSED : TransferTask.DOWNLOADING;
            boolean active = !processing && !cancelled;
            return new TransferTask(id, name, status, null, null, conversationId(), answerId(), null,
                    received, total, created, active && !paused && received > 0 && (total < 0 || received < total),
                    active && paused, active);
        }

        synchronized TransferTask terminal(JSONObject asset, boolean interrupted, String error) {
            String status = asset != null ? TransferTask.READY : cancelled ? TransferTask.CANCELLED
                    : interrupted ? TransferTask.INTERRUPTED : TransferTask.FAILED;
            return new TransferTask(id, name, status, value(asset, "id"), value(asset, "batchId"),
                    conversationId(), answerId(), cancelled || asset != null ? null : error,
                    received, total, created, false, false, false);
        }

        private String conversationId() { return origin == null ? null : origin.conversationId; }
        private String answerId() { return origin == null ? null : origin.answerId; }
    }

    private static String value(JSONObject asset, String key) {
        String value = asset == null ? "" : asset.optString(key);
        return value.isEmpty() ? null : value;
    }
}
