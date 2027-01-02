package com.example.basic;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.database.Cursor;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.MediaStore;
import androidx.core.app.NotificationCompat;
import androidx.media3.common.Effect;
import androidx.media3.common.MediaItem;
import androidx.media3.common.audio.AudioProcessor;
import androidx.media3.effect.Presentation;
import androidx.media3.transformer.Composition;
import androidx.media3.transformer.EditedMediaItem;
import androidx.media3.transformer.Effects;
import androidx.media3.transformer.ExportException;
import androidx.media3.transformer.ExportResult;
import androidx.media3.transformer.ProgressHolder;
import androidx.media3.transformer.Transformer;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

public class EditService extends Service {
    public static final String ACTION_START = "EDIT_START";
    public static final String ACTION_CANCEL = "EDIT_CANCEL";
    // Alamat rekaman yang dipilih pengguna (content://...)
    public static final String EXTRA_INPUT = "input";
    // Resolusi 2X: true = tinggi dikali 2, false = tanpa ubah resolusi
    public static final String EXTRA_RESOLUTION = "resolution";
    // Frame gen: 1 = tanpa, 2/3/4 = belum tersedia (hanya dicatat)
    public static final String EXTRA_FRAME_GEN = "frame_gen";

    private static final float FACTOR = 2f;
    private static final String CHANNEL = "edit";
    private static final String FOLDER = "Download/Rekam/2X resolution";
    private static final int PROGRESS_ID = 2;
    private static final int DONE_ID = 3;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ProgressHolder holder = new ProgressHolder();
    private Transformer transformer;
    private String tempPath = "";
    private String outName = "";
    private String note = "";
    private boolean finished;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (finished || transformer == null) return;
            int state = transformer.getProgress(holder);
            if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                getSystemService(NotificationManager.class).notify(PROGRESS_ID, progress(holder.progress));
            }
            main.postDelayed(this, 500);
        }
    };

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) return START_NOT_STICKY;

        if (ACTION_CANCEL.equals(intent.getAction())) {
            cancel();
            return START_NOT_STICKY;
        }
        if (!ACTION_START.equals(intent.getAction()) || transformer != null) return START_NOT_STICKY;

        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(
                new NotificationChannel(CHANNEL, "Proses video", NotificationManager.IMPORTANCE_LOW));

        // Wajib memanggil startForeground dulu, walaupun nanti langsung gagal
        Notification first = progress(0);
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(PROGRESS_ID, first, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(PROGRESS_ID, first);
        }

        String chosen = intent.getStringExtra(EXTRA_INPUT);
        Uri input = chosen != null ? Uri.parse(chosen) : latestRecording();
        if (input == null) {
            finish(false, "Belum ada rekaman di Download/Rekam");
            return START_NOT_STICKY;
        }

        boolean resolution = intent.getBooleanExtra(EXTRA_RESOLUTION, true);
        int frameGen = intent.getIntExtra(EXTRA_FRAME_GEN, 1);
        if (frameGen > 1) note = "Frame gen " + frameGen + "X belum tersedia, hanya resolusi yang diproses.";

        int source = sourceHeight(input);
        if (source <= 0) {
            finish(false, "Tidak bisa membaca ukuran video");
            return START_NOT_STICKY;
        }
        // Tinggi tujuan dibuat genap, sesuai syarat encoder
        int target = resolution ? (Math.round(source * FACTOR) & ~1) : 0;
        start(input, target, resolution);
        return START_NOT_STICKY;
    }

    // Tinggi video yang tampil (sudah memperhitungkan rotasi). 0 kalau gagal dibaca.
    private int sourceHeight(Uri uri) {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        int result = 0;
        try {
            r.setDataSource(this, uri);
            String h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
            String w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH);
            String rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION);
            if (h != null && w != null) {
                int height = Integer.parseInt(h);
                int width = Integer.parseInt(w);
                int turn = rot == null ? 0 : Integer.parseInt(rot);
                result = (turn == 90 || turn == 270) ? width : height;
            }
        } catch (Throwable e) {
            result = 0;
        }
        try {
            r.release();
        } catch (Throwable ignored) {
        }
        return result;
    }

    // Rekaman terbaru yang disimpan Rexfy di Download/Rekam (cadangan)
    private Uri latestRecording() {
        Uri collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
        String[] columns = {MediaStore.Downloads._ID};
        String where = MediaStore.Downloads.RELATIVE_PATH + " LIKE ? AND "
                + MediaStore.Downloads.DISPLAY_NAME + " LIKE ?";
        String[] args = {"Download/Rekam%", "rekam_%"};
        try (Cursor c = getContentResolver().query(collection, columns, where, args,
                MediaStore.Downloads.DATE_ADDED + " DESC")) {
            if (c != null && c.moveToFirst()) {
                return ContentUris.withAppendedId(collection, c.getLong(0));
            }
        }
        return null;
    }

    private void start(Uri input, int target, boolean resolution) {
        outName = (resolution ? "rekam_2x_" : "rekam_") + System.currentTimeMillis() + ".mp4";
        tempPath = new File(getCacheDir(), outName).getAbsolutePath();

        // Tanpa ubah resolusi, daftar efek video dibiarkan kosong
        List<Effect> video = new ArrayList<>();
        if (resolution) video.add(Presentation.createForHeight(target));
        List<AudioProcessor> audio = new ArrayList<>();
        EditedMediaItem item = new EditedMediaItem.Builder(MediaItem.fromUri(input.toString()))
                .setEffects(new Effects(audio, video))
                .build();

        transformer = new Transformer.Builder(this)
                .addListener(new Transformer.Listener() {
                    @Override
                    public void onCompleted(Composition composition, ExportResult result) {
                        saveInBackground();
                    }

                    @Override
                    public void onError(Composition composition, ExportResult result, ExportException e) {
                        new File(tempPath).delete();
                        finish(false, "Gagal: " + e.getMessage());
                    }
                })
                .build();
        transformer.start(item, tempPath);
        main.post(tick);
    }

    // Menyalin hasil dari cache ke Download/Rekam/2X resolution, di thread terpisah (file bisa besar)
    private void saveInBackground() {
        new Thread(() -> {
            boolean ok = copyToDownloads(new File(tempPath), outName);
            new File(tempPath).delete();
            main.post(() -> finish(ok, ok ? FOLDER + "/" + outName : "Gagal menyimpan ke Download"));
        }, "edit-save").start();
    }

    private boolean copyToDownloads(File src, String name) {
        ContentValues values = new ContentValues();
        values.put(MediaStore.Downloads.DISPLAY_NAME, name);
        values.put(MediaStore.Downloads.MIME_TYPE, "video/mp4");
        values.put(MediaStore.Downloads.RELATIVE_PATH, FOLDER);
        Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
        if (uri == null) return false;
        try (InputStream in = new FileInputStream(src);
             OutputStream out = getContentResolver().openOutputStream(uri)) {
            if (out == null) return false;
            byte[] buffer = new byte[64 * 1024];
            int n;
            while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
            return true;
        } catch (IOException e) {
            getContentResolver().delete(uri, null, null);
            return false;
        }
    }

    private void cancel() {
        if (finished) return;
        if (transformer != null) transformer.cancel();
        if (tempPath != null && !tempPath.isEmpty()) new File(tempPath).delete();
        finish(false, "Dibatalkan");
    }

    private void finish(boolean ok, String message) {
        if (finished) return;
        finished = true;
        main.removeCallbacks(tick);
        if (!note.isEmpty()) message = message + "\n" + note;
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.notify(DONE_ID, doneNotification(ok, message));
        stopForeground(Service.STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private Notification progress(int percent) {
        Intent cancel = new Intent(this, EditService.class).setAction(ACTION_CANCEL);
        PendingIntent pi = PendingIntent.getService(this, 1, cancel, PendingIntent.FLAG_IMMUTABLE);
        return new NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("Memproses video")
                .setContentText(percent + "%")
                .setProgress(100, percent, false)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(0, "Batal", pi)
                .build();
    }

    private Notification doneNotification(boolean ok, String message) {
        return new NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(ok ? "Selesai" : "Tidak selesai")
                .setContentText(message)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(message))
                .setAutoCancel(true)
                .build();
    }
}
