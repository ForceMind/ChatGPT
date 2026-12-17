package com.forcemind.chatgpt.profiles;

/** Read-only account-owned download state for the asset screen. */
final class TransferTask {
    static final String DOWNLOADING = "downloading";
    static final String PAUSED = "paused";
    static final String PROCESSING = "processing";
    static final String READY = "ready";
    static final String INTERRUPTED = "interrupted";
    static final String FAILED = "failed";
    static final String CANCELLED = "cancelled";

    final String id, name, status, assetId, batchId, conversationId, answerId, error;
    final long receivedBytes, totalBytes, createdAt;
    final boolean canPause, canResume, canCancel;

    TransferTask(String id, String name, String status, String assetId, String batchId,
                 String conversationId, String answerId, String error, long received, long total, long created,
                 boolean canPause, boolean canResume, boolean canCancel) {
        this.id = id;
        this.name = name;
        this.status = status;
        this.assetId = assetId;
        this.batchId = batchId;
        this.conversationId = conversationId;
        this.answerId = answerId;
        this.error = error;
        receivedBytes = received;
        totalBytes = total;
        createdAt = created;
        this.canPause = canPause;
        this.canResume = canResume;
        this.canCancel = canCancel;
    }
}
