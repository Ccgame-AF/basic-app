package com.example.basic;

import android.Manifest;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

public class MainActivity extends AppCompatActivity {
    private WebView web;
    private SharedPreferences prefs;

    private final ActivityResultLauncher<String[]> pickImage =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri == null) return;
                getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                Prefs.saveBg(this, uri.toString(), false);
                pushState();
            });

    private final ActivityResultLauncher<String[]> pickVideo =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri == null) return;
                getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                Prefs.saveBg(this, uri.toString(), true);
                pushState();
            });

    // Memilih rekaman, lalu menanyakan resolusi dan frame gen secara terpisah
    private final ActivityResultLauncher<String[]> pickRecording =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri == null) return;
                askResolution(uri.toString());
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // Layar penuh: status bar dan navigation bar transparan, aplikasi menggambar di belakangnya
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 28) {
            getWindow().getAttributes().layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        hideBars();

        setContentView(R.layout.activity_main);
        prefs = getSharedPreferences("rexfy_prefs", MODE_PRIVATE);

        if (Build.VERSION.SDK_INT >= 33) {
            ActivityCompat.requestPermissions(this,
                    new String[]{Manifest.permission.POST_NOTIFICATIONS}, 2);
        }

        web = findViewById(R.id.web);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        web.setBackgroundColor(0xFF000000);
        web.addJavascriptInterface(new Bridge(), "Android");
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                pushState();
            }
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                openUrl(request.getUrl().toString());
                return true;
            }
        });
        web.loadUrl("file:///android_asset/index.html");
    }

    // Pilihan 1: resolusi 2X, atau tanpa perubahan resolusi
    private void askResolution(String input) {
        new AlertDialog.Builder(this)
                .setTitle("Resolusi")
                .setItems(new String[]{"2X resolusi (tinggi dikali 2)", "Tanpa ubah resolusi"}, (dialog, which) ->
                        askFrameGen(input, which == 0))
                .setNegativeButton("Batal", null)
                .show();
    }

    // Pilihan 2: frame gen, terpisah dari resolusi (belum tersedia, akan diisi nanti)
    private void askFrameGen(String input, boolean resolution) {
        String[] labels = {
                "Tanpa frame gen",
                "Frame gen 2X (belum tersedia)",
                "Frame gen 3X (belum tersedia)",
                "Frame gen 4X (belum tersedia)"
        };
        int[] multipliers = {1, 2, 3, 4};
        new AlertDialog.Builder(this)
                .setTitle("Frame gen")
                .setItems(labels, (dialog, which) -> {
                    Intent edit = new Intent(this, EditService.class);
                    edit.setAction(EditService.ACTION_START);
                    edit.putExtra(EditService.EXTRA_INPUT, input);
                    edit.putExtra(EditService.EXTRA_RESOLUTION, resolution);
                    edit.putExtra(EditService.EXTRA_FRAME_GEN, multipliers[which]);
                    startForegroundService(edit);
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    // Menyembunyikan status bar dan navigation bar, sampai layar digeser dari tepinya
    private void hideBars() {
        WindowInsetsControllerCompat insets =
                new WindowInsetsControllerCompat(getWindow(), getWindow().getDecorView());
        insets.hide(WindowInsetsCompat.Type.systemBars());
        insets.setSystemBarsBehavior(
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideBars();
    }

    // Mengirim pengaturan dan status ke halaman
    private void pushState() {
        if (web == null) return;
        boolean recording = RecordState.isRecording;
        boolean overlay = OverlayService.running;
        String bg = Prefs.bgUri(this);
        boolean video = Prefs.bgIsVideo(this);

        String js = "rexfySetState(" + recording + "," + overlay + ");"
                + "rexfySetBackground(" + (bg == null ? "null" : "'" + bg.replace("'", "\\'") + "'") + "," + video + ");"
                + "rexfySetSettings({"
                + "blur:" + Prefs.blur(this) + ","
                + "glass_blur:" + prefs.getInt(Prefs.KEY_GLASS_BLUR, 4) + ","
                + "glass_tint:" + prefs.getInt(Prefs.KEY_GLASS_TINT, 0) + ","
                + "glass_reflect:" + prefs.getInt(Prefs.KEY_GLASS_REFLECT, 50) + ","
                + "glass_edge:" + prefs.getInt(Prefs.KEY_GLASS_EDGE, 40) / 20 + ","
                + "glass_text:'" + prefs.getString(Prefs.KEY_TEXT, Prefs.DEF_TEXT) + "',"
                + "glass_btn:'" + prefs.getString(Prefs.KEY_BUTTON_BG, Prefs.DEF_BUTTON_BG) + "',"
                + "glass_btn_line:'" + prefs.getString(Prefs.KEY_BUTTON_STROKE, Prefs.DEF_BUTTON_STROKE) + "',"
                + "glass_title:'" + prefs.getString(Prefs.KEY_TITLE_BG, Prefs.DEF_TITLE_BG) + "',"
                + "glass_title_line:'" + prefs.getString(Prefs.KEY_TITLE_STROKE, Prefs.DEF_TITLE_STROKE) + "',"
                + "glass_info:'" + prefs.getString(Prefs.KEY_INFO_BG, Prefs.DEF_INFO_BG) + "',"
                + "glass_info_line:'" + prefs.getString(Prefs.KEY_INFO_STROKE, Prefs.DEF_INFO_STROKE) + "'"
                + "});";
        web.post(() -> web.evaluateJavascript(js, null));
    }

    private void openUrl(String url) {
        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
    }

    // Jembatan dari halaman ke Java: tombol di halaman memanggil fungsi di sini
    private class Bridge {
        @JavascriptInterface
        public void toggleOverlay() {
            runOnUiThread(() -> {
                if (OverlayService.running) {
                    Intent hide = new Intent(MainActivity.this, OverlayService.class);
                    hide.setAction(OverlayService.ACTION_HIDE);
                    startService(hide);
                    return;
                }
                if (!Settings.canDrawOverlays(MainActivity.this)) {
                    Intent perm = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:" + getPackageName()));
                    startActivity(perm);
                    return;
                }
                Intent show = new Intent(MainActivity.this, OverlayService.class);
                show.setAction(OverlayService.ACTION_SHOW);
                startForegroundService(show);
            });
        }

        @JavascriptInterface
        public void toggleRecord() {
            runOnUiThread(() -> {
                if (RecordState.isRecording) {
                    Intent stop = new Intent(MainActivity.this, RecordService.class);
                    stop.setAction(RecordService.ACTION_STOP);
                    startService(stop);
                } else {
                    startActivity(new Intent(MainActivity.this, CaptureActivity.class));
                }
            });
        }

        @JavascriptInterface
        public void openGithub() {
            runOnUiThread(() -> openUrl("https://github.com/Ccgame-AF/RexFY/releases"));
        }

        // Tombol "Uji proses video": pilih rekaman, lalu pilih resolusi dan frame gen
        @JavascriptInterface
        public void testEdit() {
            runOnUiThread(() -> pickRecording.launch(new String[]{"video/*"}));
        }

        @JavascriptInterface
        public void pickImage() {
            runOnUiThread(() -> pickImage.launch(new String[]{"image/*"}));
        }

        @JavascriptInterface
        public void pickVideo() {
            runOnUiThread(() -> pickVideo.launch(new String[]{"video/*"}));
        }

        @JavascriptInterface
        public void clearBg() {
            runOnUiThread(() -> {
                Prefs.clearBg(MainActivity.this);
                pushState();
            });
        }

        // Dipanggil dari halaman saat pengaturan berubah
        @JavascriptInterface
        public void save(String key, String value) {
            runOnUiThread(() -> {
                switch (key) {
                    case "blur":
                        Prefs.saveBlur(MainActivity.this, Integer.parseInt(value));
                        break;
                    case "glass_blur":
                    case "glass_tint":
                    case "glass_reflect":
                    case "glass_edge":
                        int v = Integer.parseInt(value);
                        if (key.equals("glass_edge")) v = v * 20;
                        prefs.edit().putInt(key.equals("glass_blur") ? Prefs.KEY_GLASS_BLUR
                                : key.equals("glass_tint") ? Prefs.KEY_GLASS_TINT
                                : key.equals("glass_reflect") ? Prefs.KEY_GLASS_REFLECT
                                : Prefs.KEY_GLASS_EDGE, v).apply();
                        break;
                    default:
                        String prefKey = key.equals("glass_text") ? Prefs.KEY_TEXT
                                : key.equals("glass_btn") ? Prefs.KEY_BUTTON_BG
                                : key.equals("glass_btn_line") ? Prefs.KEY_BUTTON_STROKE
                                : key.equals("glass_title") ? Prefs.KEY_TITLE_BG
                                : key.equals("glass_title_line") ? Prefs.KEY_TITLE_STROKE
                                : key.equals("glass_info") ? Prefs.KEY_INFO_BG
                                : key.equals("glass_info_line") ? Prefs.KEY_INFO_STROKE
                                : null;
                        if (prefKey != null) Prefs.saveColor(MainActivity.this, prefKey, value);
                }
            });
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (FloatingButton.stoppedByButton) FloatingButton.stoppedByButton = false;
        pushState();
    }

    @Override
    protected void onDestroy() {
        if (web != null) web.destroy();
        super.onDestroy();
    }
}
