package com.forcemind.chatgpt.profiles;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;

import java.util.List;

final class AssetCenterDownloadIcon extends Drawable {
    private final int size;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float arc = 360;
    private boolean transferring;
    private int alpha = 255;

    AssetCenterDownloadIcon(int size) {
        this.size = size;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.7f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
    }

    void setTransfers(List<TransferTask> tasks) {
        double received = 0, total = 0;
        boolean active = false;
        for (TransferTask task : tasks) {
            if (!AssetCenterDownloads.active(task)) continue;
            active = true;
            if (task.totalBytes <= 0) continue;
            total += task.totalBytes;
            received += Math.min(task.receivedBytes, task.totalBytes);
        }
        transferring = active;
        arc = total > 0 ? (float) Math.max(8, 360 * received / total) : 70;
        invalidateSelf();
    }

    @Override public void draw(Canvas canvas) {
        canvas.save();
        canvas.translate(getBounds().left, getBounds().top);
        canvas.scale(getBounds().width() / 24f, getBounds().height() / 24f);
        paint.setColor(transferring ? Color.rgb(215, 215, 215) : Color.rgb(23, 23, 23));
        paint.setAlpha(alpha);
        canvas.drawCircle(12, 12, 9.5f, paint);
        paint.setColor(Color.rgb(23, 23, 23));
        paint.setAlpha(alpha);
        if (transferring) canvas.drawArc(2.5f, 2.5f, 21.5f, 21.5f, -90, arc, false, paint);
        canvas.drawLine(12, 7.5f, 12, 16, paint);
        canvas.drawLine(12, 16, 8.7f, 12.7f, paint);
        canvas.drawLine(12, 16, 15.3f, 12.7f, paint);
        canvas.restore();
    }

    @Override public int getIntrinsicWidth() { return size; }
    @Override public int getIntrinsicHeight() { return size; }
    @Override public void setAlpha(int value) { alpha = value; invalidateSelf(); }
    @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
