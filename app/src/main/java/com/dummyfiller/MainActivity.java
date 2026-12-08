package com.dummyfiller;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.view.Gravity;
import android.database.Cursor;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.view.WindowManager;
import android.widget.*;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;

public class MainActivity extends Activity {
    private static final long MB = 1L << 20, GB = 1L << 30;
    private File dir;
    private TextView freeText, filesText, status, hint, path;
    private EditText input;
    private Segmented mode, unit, fill;
    private View fillBox;
    private ProgressBar bar;
    private TextView start, delete;
    private volatile Filler filler;
    private boolean night;
    private float density;
    private int bg, card, edge, ink, sub, accent, track, danger;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        dir = getExternalFilesDir(null);
        if (dir == null) dir = getFilesDir();
        density = getResources().getDisplayMetrics().density;
        night = isNight(getResources().getConfiguration());
        bg = night ? 0xFF000000 : 0xFFF1F1F4;
        card = night ? 0xE61C1C1F : 0xE6FFFFFF;
        edge = night ? 0x2EFFFFFF : 0xFFFFFFFF;
        ink = night ? 0xFFFAFAFA : 0xFF101012;
        sub = night ? 0xFF9B9BA1 : 0xFF6E6E76;
        accent = night ? 0xFF3E91FF : 0xFF0381FE;
        track = night ? 0xFF2C2C30 : 0xFFE6E6EB;
        danger = night ? 0xFFFF6B5E : 0xFFE5392B;

        LinearLayout page = column();
        page.setPadding(dp(12), 0, dp(12), dp(16));

        TextView title = label(page, "더미 파일", 34, ink);
        title.setIncludeFontPadding(false);
        title.setPadding(dp(14), dp(4), dp(14), 0);

        LinearLayout hero = card(page);
        label(hero, "남은 공간", 14, sub);
        freeText = label(hero, "", 36, ink);
        freeText.setTypeface(Typeface.DEFAULT_BOLD);
        filesText = label(hero, "", 14, sub);

        LinearLayout setup = card(page);
        mode = new Segmented(setup, "용량만큼 만들기", "용량만 남기기");
        hint = label(setup, "", 13, sub);
        hint.setPadding(dp(4), dp(10), dp(4), dp(10));

        input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        input.setHint("용량 입력");
        input.setSingleLine(true);
        input.setTextSize(22);
        input.setTextColor(ink);
        input.setHintTextColor(sub);
        input.setBackground(round(track, 20, 0));
        input.setPadding(dp(18), dp(14), dp(18), dp(14));
        setup.addView(input, spaced(0));
        unit = new Segmented(setup, "MB", "GB");

        LinearLayout fillCard = card(page);
        label(fillCard, "파일 내용", 14, sub).setPadding(dp(4), 0, 0, 0);
        fill = new Segmented(fillCard, "랜덤 데이터", "0으로 채우기");
        fillBox = fillCard;

        LinearLayout place = card(page);
        label(place, "저장 위치", 14, sub);
        path = label(place, "", 15, ink);
        path.setTextIsSelectable(true);
        path.setPadding(0, dp(6), 0, 0);

        mode.onChange = this::showMode;
        showMode();

        ScrollView scroll = new ScrollView(this);
        scroll.addView(page);

        LinearLayout dock = column();
        dock.setBackground(round(card, 34, edge));
        dock.setElevation(dp(10));
        dock.setPadding(dp(12), dp(12), dp(12), dp(12));
        status = label(dock, "", 13, sub);
        status.setGravity(Gravity.CENTER);
        status.setPadding(dp(8), 0, dp(8), dp(8));
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        ClipDrawable done = new ClipDrawable(round(accent, 4, 0), Gravity.START, ClipDrawable.HORIZONTAL);
        LayerDrawable layers = new LayerDrawable(new Drawable[]{round(track, 4, 0), done});
        layers.setId(0, android.R.id.background);
        layers.setId(1, android.R.id.progress);
        bar.setProgressDrawable(layers);
        LinearLayout.LayoutParams barSize = new LinearLayout.LayoutParams(-1, dp(8));
        barSize.setMargins(dp(8), 0, dp(8), dp(12));
        dock.addView(bar, barSize);
        start = pill("시작", accent, 0xFFFFFFFF);
        start.setOnClickListener(v -> {
            if (filler == null) start();
            else filler.cancelled = true;
        });
        dock.addView(start);
        delete = pill("더미 파일 모두 삭제", track, danger);
        delete.setOnClickListener(v -> confirmDelete());
        dock.addView(delete, spaced(8));

        LinearLayout root = column();
        root.setBackgroundColor(bg);
        root.setFitsSystemWindows(true);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout.LayoutParams dockSize = new LinearLayout.LayoutParams(-1, -2);
        dockSize.setMargins(dp(12), 0, dp(12), dp(12));
        root.addView(dock, dockSize);
        setContentView(root);

        getWindow().setStatusBarColor(bg);
        getWindow().setNavigationBarColor(bg);
        getWindow().getDecorView().setBackgroundColor(bg);
        getWindow().getDecorView().setSystemUiVisibility(night ? 0
                : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        setBusy(false);
    }

    @Override
    public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        // 작업 중에는 화면을 다시 만들지 않는다
        if (isNight(config) != night && filler == null) recreate();
    }

    private static boolean isNight(Configuration c) {
        return (c.uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    private void showMode() {
        boolean sizeMode = mode.index == 0;
        hint.setText(sizeMode ? "입력한 크기의 파일을 다운로드 폴더에 만듭니다."
                : "입력한 용량만 남도록 저장 공간을 채웁니다. 0이면 끝까지 채웁니다.");
        path.setText((sizeMode
                ? Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                : dir).getAbsolutePath());
        fillBox.setVisibility(sizeMode ? View.VISIBLE : View.GONE);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    @Override
    protected void onDestroy() {
        if (filler != null) filler.cancelled = true;
        super.onDestroy();
    }

    private void start() {
        double value;
        try {
            value = Double.parseDouble(input.getText().toString().trim());
        } catch (NumberFormatException e) {
            status.setText("용량을 숫자로 입력하세요.");
            return;
        }
        long bytes = (long) (value * (unit.index == 0 ? MB : GB));
        boolean sizeMode = mode.index == 0;
        long free = dir.getUsableSpace();
        if (sizeMode && bytes <= 0) {
            status.setText("0보다 큰 용량을 입력하세요.");
            return;
        }
        if (!sizeMode && bytes >= free) {
            status.setText("이미 남은 공간이 입력한 용량 이하입니다.");
            return;
        }
        if (sizeMode && bytes > free) {
            status.setText("남은 공간(" + format(free) + ")보다 큰 용량은 만들 수 없습니다.");
            return;
        }
        if (sizeMode && Build.VERSION.SDK_INT < 29 && checkSelfPermission(
                android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.WRITE_EXTERNAL_STORAGE}, 1);
            status.setText("저장 권한을 허용한 뒤 다시 시작을 누르세요.");
            return;
        }
        boolean zero = sizeMode && fill.index == 1;
        long size = sizeMode ? bytes : Long.MAX_VALUE;
        long keep = sizeMode ? 0 : bytes;
        long total = Math.max(1, sizeMode ? bytes : free - keep);
        String name = "dummy_" + System.currentTimeMillis() + ".bin";
        Filler job = new Filler();
        filler = job;
        setBusy(true);
        new Thread(() -> {
            String result;
            long[] last = {0};
            try {
                Target target = open(name, sizeMode);
                long done = job.write(target.out, zero, size, keep, dir::getUsableSpace, n -> {
                    long now = System.currentTimeMillis();
                    if (now - last[0] < 200) return;
                    last[0] = now;
                    runOnUiThread(() -> {
                        bar.setProgress((int) Math.min(1000, n * 1000 / total));
                        status.setText("쓰는 중: " + format(n) + " / " + format(total));
                        freeText.setText(format(dir.getUsableSpace()));
                    });
                });
                target.close();
                if (job.cancelled) result = "중지함: " + format(done);
                else if (sizeMode && done < size) result = "공간 부족으로 " + format(done) + "까지 생성";
                else result = "완료: " + format(done) + (sizeMode ? " (다운로드 폴더: " + name + ")" : "");
            } catch (Exception e) {
                result = "실패: 파일을 쓸 수 없습니다. 남은 공간을 확인하세요.";
            }
            String message = result;
            runOnUiThread(() -> {
                filler = null;
                bar.setProgress(job.cancelled ? 0 : 1000);
                status.setText(message);
                setBusy(false);
                refresh();
            });
        }).start();
    }

    /** 쓰기 대상. 방식 1은 다운로드 폴더, 방식 2는 앱 전용 폴더. */
    private static final class Target {
        FileOutputStream out;
        ParcelFileDescriptor descriptor;
        Runnable after;

        void close() throws IOException {
            if (descriptor != null) descriptor.close();
            if (after != null) after.run();
        }
    }

    private Target open(String name, boolean downloads) throws IOException {
        Target t = new Target();
        if (downloads && Build.VERSION.SDK_INT >= 29) {
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            values.put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream");
            Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (uri == null) throw new IOException();
            t.descriptor = getContentResolver().openFileDescriptor(uri, "w");
            if (t.descriptor == null) throw new IOException();
            t.out = new FileOutputStream(t.descriptor.getFileDescriptor());
        } else {
            File file = new File(downloads ? publicDownloads() : dir, name);
            t.out = new FileOutputStream(file);
            if (downloads) t.after = () -> scan(file);
        }
        return t;
    }

    private static File publicDownloads() {
        File d = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        d.mkdirs();
        return d;
    }

    private void scan(File file) {
        MediaScannerConnection.scanFile(this, new String[]{file.getPath()}, null, null);
    }

    private void confirmDelete() {
        new AlertDialog.Builder(this)
                .setMessage("더미 파일을 모두 삭제할까요?")
                .setPositiveButton("삭제", (d, w) -> {
                    int failed = 0;
                    for (Dummy f : dummies()) if (!f.delete.getAsBoolean()) failed++;
                    bar.setProgress(0);
                    status.setText(failed == 0 ? "삭제했습니다." : failed + "개를 삭제하지 못했습니다.");
                    refresh();
                })
                .setNegativeButton("취소", null)
                .show();
    }

    private static final class Dummy {
        final long size;
        final BooleanSupplier delete;

        Dummy(long size, BooleanSupplier delete) {
            this.size = size;
            this.delete = delete;
        }
    }

    private static boolean isDummy(String n) {
        return n.startsWith("dummy_") && n.endsWith(".bin");
    }

    private List<Dummy> dummies() {
        List<Dummy> list = new ArrayList<>();
        addFiles(list, dir);
        if (Build.VERSION.SDK_INT < 29) {
            addFiles(list, publicDownloads());
            return list;
        }
        Uri base = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
        String[] columns = {MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME};
        try (Cursor c = getContentResolver().query(base, columns, null, null, null)) {
            while (c != null && c.moveToNext()) {
                if (!isDummy(c.getString(1))) continue;
                Uri uri = ContentUris.withAppendedId(base, c.getLong(0));
                long size = 0;
                try (ParcelFileDescriptor p = getContentResolver().openFileDescriptor(uri, "r")) {
                    if (p != null) size = p.getStatSize();
                } catch (Exception ignored) { }
                list.add(new Dummy(size, () -> {
                    try {
                        return getContentResolver().delete(uri, null, null) > 0;
                    } catch (SecurityException e) {
                        return false;
                    }
                }));
            }
        }
        return list;
    }

    private void addFiles(List<Dummy> list, File folder) {
        File[] files = folder.listFiles((d, n) -> isDummy(n));
        if (files == null) return;
        for (File f : files) {
            list.add(new Dummy(f.length(), () -> {
                boolean ok = f.delete();
                scan(f);
                return ok;
            }));
        }
    }

    private void refresh() {
        long total = 0;
        List<Dummy> files = dummies();
        for (Dummy f : files) total += f.size;
        freeText.setText(format(dir.getUsableSpace()));
        filesText.setText("더미 파일 " + files.size() + "개, " + format(total));
    }

    private void setBusy(boolean busy) {
        start.setText(busy ? "중지" : "시작");
        start.setBackground(round(busy ? danger : accent, 28, 0));
        delete.setEnabled(!busy);
        delete.setAlpha(busy ? 0.4f : 1f);
        input.setEnabled(!busy);
        mode.setEnabled(!busy);
        unit.setEnabled(!busy);
        fill.setEnabled(!busy);
        if (busy) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private static String format(long b) {
        return b >= GB ? String.format(Locale.US, "%.2f GB", (double) b / GB)
                : String.format(Locale.US, "%.1f MB", (double) b / MB);
    }

    private int dp(int v) {
        return Math.round(v * density);
    }

    private GradientDrawable round(int color, int radius, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radius));
        if (stroke != 0) d.setStroke(dp(1), stroke);
        return d;
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private LinearLayout.LayoutParams spaced(int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(top);
        return p;
    }

    private LinearLayout card(LinearLayout parent) {
        LinearLayout c = column();
        c.setBackground(round(card, 28, edge));
        c.setElevation(dp(2));
        c.setPadding(dp(18), dp(18), dp(18), dp(18));
        parent.addView(c, spaced(12));
        return c;
    }

    private TextView label(LinearLayout parent, String value, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(value);
        t.setTextSize(sp);
        t.setTextColor(color);
        parent.addView(t);
        return t;
    }

    private TextView pill(String value, int fillColor, int textColor) {
        TextView t = new TextView(this);
        t.setText(value);
        t.setTextSize(17);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(textColor);
        t.setGravity(Gravity.CENTER);
        t.setBackground(round(fillColor, 28, 0));
        t.setMinHeight(dp(56));
        t.setClickable(true);
        t.setFocusable(true);
        return t;
    }

    /** 둘 중 하나를 고르는 알약 모양 선택기. */
    private final class Segmented {
        int index;
        Runnable onChange;
        private final TextView[] items = new TextView[2];

        Segmented(LinearLayout parent, String first, String second) {
            LinearLayout row = new LinearLayout(MainActivity.this);
            row.setBackground(round(track, 26, 0));
            row.setPadding(dp(4), dp(4), dp(4), dp(4));
            String[] names = {first, second};
            for (int i = 0; i < 2; i++) {
                int n = i;
                TextView t = new TextView(MainActivity.this);
                t.setText(names[i]);
                t.setTextSize(15);
                t.setGravity(Gravity.CENTER);
                t.setMinHeight(dp(44));
                t.setFocusable(true);
                t.setOnClickListener(v -> {
                    index = n;
                    paint();
                    if (onChange != null) onChange.run();
                });
                items[i] = t;
                row.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
            }
            parent.addView(row, spaced(10));
            paint();
        }

        void setEnabled(boolean enabled) {
            for (TextView t : items) t.setEnabled(enabled);
        }

        private void paint() {
            for (int i = 0; i < 2; i++) {
                boolean on = i == index;
                items[i].setSelected(on);
                items[i].setTextColor(on ? ink : sub);
                items[i].setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                items[i].setBackground(on ? round(night ? 0xFF4A4A50 : 0xFFFFFFFF, 22, edge) : null);
            }
        }
    }
}
