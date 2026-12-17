package com.forcemind.chatgpt.profiles;

import android.content.Context;
import android.util.AtomicFile;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** Bounded download history. Credentials, request addresses and staged files are never recorded. */
final class TransferHistory {
    static final int LIMIT = 120;
    private static final long MAX_INDEX_BYTES = 256 * 1024;
    private final File directory;

    TransferHistory(Context context) {
        directory = new File(context.getNoBackupFilesDir(), "asset-transfers-v1");
    }

    private AtomicFile fileFor(String accountId) throws IOException {
        WorkspaceState.profile(accountId);
        if (Files.isSymbolicLink(directory.toPath()) || (!directory.isDirectory() && !directory.mkdir()))
            throw new IOException("下载记录目录不可用");
        File file = new File(directory, accountId + ".json");
        for (File path : new File[]{file, new File(file + ".bak"), new File(file + ".new")}) {
            if (Files.isSymbolicLink(path.toPath()) || path.length() > MAX_INDEX_BYTES)
                throw new IOException("下载记录文件不可用");
        }
        return new AtomicFile(file);
    }

    List<TransferTask> read(String accountId) throws Exception {
        List<TransferTask> tasks = new ArrayList<>();
        AtomicFile file = fileFor(accountId);
        if (!file.getBaseFile().exists() && !new File(file.getBaseFile() + ".bak").exists()) return tasks;
        JSONObject root = new JSONObject(new String(file.readFully(), StandardCharsets.UTF_8));
        if (root.getInt("schema") != 1 || !accountId.equals(root.getString("accountId")))
            throw new IOException("下载记录账号不匹配");
        JSONArray rows = root.getJSONArray("tasks");
        if (rows.length() > LIMIT) throw new IOException("下载记录超过数量上限");
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            String id = row.getString("id");
            WorkspaceState.profile(id);
            String status = row.getString("status");
            String error = optional(row, "error", 256);
            if (TransferTask.DOWNLOADING.equals(status) || TransferTask.PAUSED.equals(status)
                    || TransferTask.PROCESSING.equals(status)) {
                status = TransferTask.INTERRUPTED;
                error = "应用退出前未完成下载";
            }
            if (!TransferTask.READY.equals(status) && !TransferTask.INTERRUPTED.equals(status)
                    && !TransferTask.FAILED.equals(status) && !TransferTask.CANCELLED.equals(status)) continue;
            long total = row.getLong("total"), received = row.getLong("received"), created = row.getLong("created");
            if (total < -1 || total > AssetLedger.MAX_FILE || received < 0 || received > AssetLedger.MAX_FILE || created < 0)
                throw new IOException("下载记录进度无效");
            tasks.add(new TransferTask(id, AssetLedger.filename(row.getString("name")), status,
                    optional(row, "assetId", 100), optional(row, "batchId", 128),
                    optional(row, "conversationId", 128), optional(row, "answerId", 128),
                    error, received, total, created, false, false, false));
        }
        return tasks;
    }

    void write(String accountId, List<TransferTask> tasks) throws Exception {
        JSONArray rows = new JSONArray();
        for (int i = 0; i < Math.min(tasks.size(), LIMIT); i++) {
            TransferTask t = tasks.get(i);
            rows.put(new JSONObject().put("id", t.id).put("name", t.name).put("status", t.status)
                    .put("assetId", t.assetId).put("batchId", t.batchId).put("conversationId", t.conversationId)
                    .put("answerId", t.answerId).put("error", t.error).put("received", t.receivedBytes)
                    .put("total", t.totalBytes).put("created", t.createdAt));
        }
        byte[] bytes = new JSONObject().put("schema", 1).put("accountId", accountId).put("tasks", rows)
                .toString().getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_INDEX_BYTES) throw new IOException("下载记录过大");
        AtomicFile file = fileFor(accountId);
        FileOutputStream output = file.startWrite();
        try {
            output.write(bytes);
            file.finishWrite(output);
        } catch (IOException | RuntimeException failure) {
            file.failWrite(output);
            throw failure;
        }
    }

    private static String optional(JSONObject row, String key, int limit) {
        String value = row.optString(key, "");
        return value.isEmpty() || value.length() > limit ? null : value;
    }
}
