package com.ccd.phonebridge;

import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.os.Handler;
import android.os.Looper;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;

/** Wraps MediaProjection + ImageReader to grab the latest screen frame as PNG bytes. */
public class ScreenCapture {

    private MediaProjection projection;
    private VirtualDisplay display;
    private ImageReader reader;
    private int width, height, dpi;
    private final Handler handler = new Handler(Looper.getMainLooper());

    public synchronized boolean start(MediaProjection mp, int w, int h, int d) {
        stop();
        if (mp == null) return false;
        this.projection = mp;
        this.width = w; this.height = h; this.dpi = d;
        try {
            projection.registerCallback(new MediaProjection.Callback() {
                @Override public void onStop() { stop(); }
            }, handler);
            reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2);
            display = projection.createVirtualDisplay(
                    "phonebridge",
                    w, h, d,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    reader.getSurface(), null, handler);
            return true;
        } catch (Exception e) {
            stop();
            return false;
        }
    }

    public boolean isActive() { return reader != null; }

    /** Grab the latest frame as PNG. Returns null if no frame yet. */
    public synchronized byte[] latestPng() {
        if (reader == null) return null;
        Image image = null;
        try {
            image = reader.acquireLatestImage();
            if (image == null) {
                // give the mirror a brief moment on first call
                try { Thread.sleep(120); } catch (InterruptedException ignored) {}
                image = reader.acquireLatestImage();
            }
            if (image == null) return null;
            Image.Plane[] planes = image.getPlanes();
            ByteBuffer buffer = planes[0].getBuffer();
            int pixelStride = planes[0].getPixelStride();
            int rowStride = planes[0].getRowStride();
            int rowPadding = rowStride - pixelStride * width;
            Bitmap bmp = Bitmap.createBitmap(width + rowPadding / pixelStride, height, Bitmap.Config.ARGB_8888);
            bmp.copyPixelsFromBuffer(buffer);
            Bitmap cropped = (rowPadding == 0) ? bmp : Bitmap.createBitmap(bmp, 0, 0, width, height);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            cropped.compress(Bitmap.CompressFormat.PNG, 100, out);
            if (cropped != bmp) cropped.recycle();
            bmp.recycle();
            return out.toByteArray();
        } catch (Exception e) {
            return null;
        } finally {
            if (image != null) image.close();
        }
    }

    public synchronized void stop() {
        try { if (display != null) display.release(); } catch (Exception ignored) {}
        try { if (reader != null) reader.close(); } catch (Exception ignored) {}
        try { if (projection != null) projection.stop(); } catch (Exception ignored) {}
        display = null; reader = null; projection = null;
    }
}
