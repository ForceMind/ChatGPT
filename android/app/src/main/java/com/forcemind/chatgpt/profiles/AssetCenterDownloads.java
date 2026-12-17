package com.forcemind.chatgpt.profiles;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/** The download list and task detail share account-scoped transfer snapshots. */
final class AssetCenterDownloads extends LinearLayout {
    private static final int INK = Color.rgb(23, 23, 23);
    private final Activity activity;
    private final String accountId;
    private final TransferTracker downloads;
    private final Consumer<TransferTask> showFile;
    private final Consumer<TransferTask> showBatch;
    private final List<TransferTask> tasks = new ArrayList<>();
    private final List<Object> rows = new ArrayList<>();
    private final TransferAdapter adapter = new TransferAdapter();
    private final TextView empty;
    private AlertDialog detail;
    private LinearLayout detailFields;
    private String selectedId;

    AssetCenterDownloads(Activity activity, String accountId, TransferTracker downloads,
            Consumer<TransferTask> showFile, Consumer<TransferTask> showBatch) {
        super(activity);
        this.activity = activity;
        this.accountId = accountId;
        this.downloads = downloads;
        this.showFile = showFile;
        this.showBatch = showBatch;
        setOrientation(VERTICAL);
        empty = text("还没有下载任务\n从 ChatGPT 下载文件后，任务会显示在这里。", 14);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(dp(20), dp(42), dp(20), dp(20));
        addView(empty, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        ListView list = new ListView(activity);
        list.setDividerHeight(0);
        list.setAdapter(adapter);
        addView(list, new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1));
    }

    void update(List<TransferTask> snapshot, String query) {
        tasks.clear();
        tasks.addAll(snapshot);
        if (getVisibility() == VISIBLE) {
            rows.clear();
            appendTasks("进行中", query, 0);
            appendTasks("已完成", query, 1);
            appendTasks("已中断、失败或取消", query, 2);
            empty.setText(query.isEmpty() ? "还没有下载任务\n从 ChatGPT 下载文件后，任务会显示在这里。" : "没有匹配的下载任务");
            if (downloads.loading(accountId)) empty.setText("正在读取下载…");
            empty.setVisibility(rows.isEmpty() ? VISIBLE : GONE);
            adapter.notifyDataSetChanged();
        }
        refreshDetail();
    }

    static boolean active(TransferTask task) {
        return "downloading".equals(task.status) || "paused".equals(task.status) || "processing".equals(task.status);
    }

    private void appendTasks(String header, String query, int group) {
        boolean hasHeader = false;
        for (TransferTask task : tasks) {
            int category = active(task) ? 0 : "ready".equals(task.status) ? 1 : 2;
            if (group != category || !task.name.toLowerCase(Locale.ROOT).contains(query)) continue;
            if (!hasHeader) {
                rows.add(header);
                hasHeader = true;
            }
            rows.add(task);
        }
    }

    private final class TransferAdapter extends BaseAdapter {
        @Override public int getCount() { return rows.size(); }
        @Override public Object getItem(int position) { return rows.get(position); }
        @Override public long getItemId(int position) { return position; }
        @Override public boolean areAllItemsEnabled() { return false; }
        @Override public boolean isEnabled(int position) { return getItem(position) instanceof TransferTask; }
        @Override public View getView(int position, View previous, ViewGroup parent) {
            Object item = getItem(position);
            if (item instanceof TransferTask) {
                TaskRow row = previous instanceof TaskRow ? (TaskRow) previous : new TaskRow();
                row.bind((TransferTask) item);
                return row;
            }
            TextView heading = text((String) item, 16);
            heading.setTypeface(null, Typeface.BOLD);
            heading.setPadding(dp(4), dp(20), 0, dp(8));
            return heading;
        }
    }

    private final class TaskRow extends LinearLayout {
        final TextView name, description, badge;
        final Button batch;
        final Button action;
        final ProgressBar progress;

        TaskRow() {
            super(AssetCenterDownloads.this.activity);
            setOrientation(VERTICAL);
            setLayoutParams(new AbsListView.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
            setPadding(dp(4), dp(10), dp(4), dp(10));

            LinearLayout bar = new LinearLayout(activity);
            bar.setGravity(Gravity.CENTER_VERTICAL);
            addView(bar);
            badge = text("", 12);
            badge.setGravity(Gravity.CENTER);
            badge.setTypeface(null, Typeface.BOLD);
            GradientDrawable background = new GradientDrawable();
            background.setColor(Color.rgb(242, 242, 242));
            background.setCornerRadius(dp(10));
            badge.setBackground(background);
            bar.addView(badge, new LayoutParams(dp(44), dp(46)));

            LinearLayout labels = new LinearLayout(activity);
            labels.setOrientation(VERTICAL);
            labels.setPadding(dp(10), 0, 0, 0);
            bar.addView(labels, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1));
            name = text("", 15);
            name.setTypeface(null, Typeface.BOLD);
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            labels.addView(name);
            description = text("", 14);
            description.setTextColor(StudioTypography.MUTED);
            labels.addView(description);
            action = button("");
            bar.addView(action, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

            progress = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
            progress.setMax(1000);
            progress.setProgressTintList(ColorStateList.valueOf(INK));
            progress.setIndeterminateTintList(ColorStateList.valueOf(INK));
            LayoutParams meter = new LayoutParams(LayoutParams.MATCH_PARENT, dp(5));
            meter.topMargin = dp(10);
            addView(progress, meter);

            batch = button("查看同批次文件");
            LayoutParams shortcut = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            shortcut.topMargin = dp(6);
            addView(batch, shortcut);
        }

        void bind(TransferTask task) {
            name.setText(task.name);
            badge.setText(extension(task.name));
            description.setText(summary(task));
            setOnClickListener(view -> showDetails(task.id));
            setContentDescription(task.name + " · " + summary(task));
            action.setText(task.canPause ? "暂停" : task.canResume ? "继续" : "查看");
            action.setOnClickListener(view -> {
                if (task.canPause || task.canResume) change(task, task.canPause ? "pause" : "resume");
                else showDetails(task.id);
            });
            progress.setVisibility(active(task) && (task.totalBytes > 0 || !"paused".equals(task.status)) ? VISIBLE : GONE);
            progress.setIndeterminate(task.totalBytes <= 0 && !"paused".equals(task.status));
            if (task.totalBytes > 0) progress.setProgress((int) Math.min(1000, 1000d * task.receivedBytes / task.totalBytes));
            else if (!progress.isIndeterminate()) progress.setProgress(0);
            progress.setContentDescription(summary(task));
            batch.setVisibility("ready".equals(task.status) && present(task.batchId) ? VISIBLE : GONE);
            batch.setOnClickListener(view -> showBatch.accept(task));
        }
    }

    private String extension(String filename) {
        int dot = filename.lastIndexOf('.');
        String value = dot >= 0 ? filename.substring(dot + 1) : "";
        return value.matches("[A-Za-z0-9]{1,4}") ? value.toUpperCase(Locale.ROOT) : "文件";
    }

    private String summary(TransferTask task) {
        String label;
        switch (task.status) {
            case "downloading": label = "下载中"; break;
            case "paused": label = "已暂停"; break;
            case "processing": label = "正在归档"; break;
            case "ready": label = "已完成"; break;
            case "interrupted": label = "下载已中断"; break;
            case "cancelled": label = "已取消"; break;
            default: label = "下载失败";
        }
        String received = Formatter.formatShortFileSize(activity, Math.max(0, task.receivedBytes));
        if (task.totalBytes <= 0) return label + " · " + received;
        String total = Formatter.formatShortFileSize(activity, task.totalBytes);
        int percent = (int) Math.min(100, 100d * task.receivedBytes / task.totalBytes);
        return label + " · " + received + " / " + total + " · " + percent + "%";
    }

    private void change(TransferTask task, String operation) {
        boolean applied;
        switch (operation) {
            case "pause": applied = downloads.pause(accountId, task.id); break;
            case "resume": applied = downloads.resume(accountId, task.id); break;
            default: applied = downloads.cancelTransfer(accountId, task.id);
        }
        if (!applied) android.widget.Toast.makeText(activity, "任务状态已改变，请查看当前进度", android.widget.Toast.LENGTH_SHORT).show();
    }

    private void showDetails(String id) {
        close();
        selectedId = id;
        detailFields = new LinearLayout(activity);
        detailFields.setOrientation(VERTICAL);
        detailFields.setPadding(dp(24), dp(4), dp(24), dp(8));
        detail = new AlertDialog.Builder(activity).setTitle("下载详情").setView(detailFields).setNegativeButton("关闭", null).create();
        detail.setOnDismissListener(ignored -> {
            detail = null;
            detailFields = null;
            selectedId = null;
        });
        detail.show();
        refreshDetail();
    }

    private void refreshDetail() {
        if (detailFields == null || selectedId == null) return;
        TransferTask task = null;
        for (TransferTask candidate : tasks) if (selectedId.equals(candidate.id)) { task = candidate; break; }
        if (task == null) {
            close();
            return;
        }
        final TransferTask item = task;
        detail.setTitle(item.name);
        // Rebind only while an open task's controls change. Repainting the text preserves keyboard focus.
        String controls = item.status + "|" + item.canPause + "|" + item.canResume + "|" + item.canCancel + "|"
                + present(item.batchId) + "|" + present(item.assetId) + "|" + present(item.conversationId) + "|" + item.error;
        if (controls.equals(detailFields.getTag())) {
            ((TextView) detailFields.getChildAt(0)).setText(summary(item));
            return;
        }
        detailFields.setTag(controls);
        detailFields.removeAllViews();
        detailFields.addView(text(summary(item), 15));
        if (present(item.error)) detailFields.addView(text(item.error, 14));
        if (item.canPause) detailAction("暂停下载", () -> change(item, "pause"));
        if (item.canResume) detailAction("继续下载", () -> change(item, "resume"));
        if (item.canCancel) detailAction("取消下载", () ->
                new AlertDialog.Builder(activity).setTitle("取消这项下载？").setMessage("已完成的文件会保留。")
                    .setNegativeButton("返回", null).setPositiveButton("取消下载", (dialog, which) -> change(item, "cancel")).show());
        if ("ready".equals(item.status) && present(item.assetId)) {
            detailAction("查看文件", () -> { close(); showFile.accept(item); });
            if (present(item.batchId)) detailAction("查看同批次文件", () -> { close(); showBatch.accept(item); });
        }
        if (present(item.conversationId)) {
            detailAction("回到来源会话", () -> {
                close();
                AssetOrigin.open(activity, accountId, item.conversationId, item.answerId);
            });
        }
    }

    void close() {
        if (detail != null) detail.dismiss();
    }

    private void detailAction(String name, Runnable action) {
        Button button = button(name);
        button.setOnClickListener(view -> action.run());
        detailFields.addView(button);
    }

    private static boolean present(String value) { return value != null && !value.isEmpty(); }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private Button button(String label) {
        Button button = new Button(activity);
        StudioTypography.button(button);
        button.setText(label);
        button.setTextColor(INK);
        button.setBackgroundTintList(ColorStateList.valueOf(Color.rgb(245, 245, 245)));
        return button;
    }

    private TextView text(String label, int size) {
        TextView text = new TextView(activity);
        StudioTypography.text(text, size);
        text.setText(label);
        text.setTextColor(INK);
        return text;
    }
}
