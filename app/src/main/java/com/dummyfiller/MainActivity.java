package com.dummyfiller;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.pm.PackageManager;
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
    private TextView freeText, filesText, status;
    private EditText input;
    private Spinner unit;
    private RadioButton bySize, zeroFill;
    private RadioGroup fill;
    private ProgressBar bar;
    private Button start, cancel, delete;
    private volatile Filler filler;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        dir = getExternalFilesDir(null);
        if (dir == null) dir = getFilesDir();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);
        root.setFitsSystemWindows(true);

        freeText = text(root, 20);
        RadioGroup mode = new RadioGroup(this);
        bySize = radio(mode, "방식 1: 입력한 용량만큼 만들기");
        RadioButton byKeep = radio(mode, "방식 2: 입력한 용량만 남기고 채우기");
        bySize.setChecked(true);
        root.addView(mode);

        fill = new RadioGroup(this);
        fill.setOrientation(LinearLayout.HORIZONTAL);
        RadioButton randomFill = radio(fill, "랜덤 데이터");
        zeroFill = radio(fill, "0으로 채우기");
        randomFill.setChecked(true);
        root.addView(fill);
        mode.setOnCheckedChangeListener((g, id) ->
                fill.setVisibility(bySize.isChecked() ? View.VISIBLE : View.GONE));

        LinearLayout row = new LinearLayout(this);
        input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        input.setHint("용량");
        row.addView(input, new LinearLayout.LayoutParams(0, -2, 1));
        unit = new Spinner(this);
        unit.setAdapter(new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, new String[]{"MB", "GB"}));
        row.addView(unit);
        root.addView(row);

        start = button(root, "시작", v -> start());
        cancel = button(root, "중지", v -> { if (filler != null) filler.cancelled = true; });
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        root.addView(bar);
        status = text(root, 14);
        filesText = text(root, 14);
        delete = button(root, "더미 파일 모두 삭제", v -> confirmDelete());

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        setContentView(scroll);
        setBusy(false);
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
        long bytes = (long) (value * (unit.getSelectedItemPosition() == 0 ? MB : GB));
        boolean sizeMode = bySize.isChecked();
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
        boolean zero = sizeMode && zeroFill.isChecked();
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
                        freeText.setText("남은 공간: " + format(dir.getUsableSpace()));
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
        freeText.setText("남은 공간: " + format(dir.getUsableSpace()));
        filesText.setText("더미 파일 " + files.size() + "개, " + format(total));
    }

    private void setBusy(boolean busy) {
        start.setEnabled(!busy);
        delete.setEnabled(!busy);
        cancel.setEnabled(busy);
        if (busy) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private static String format(long b) {
        return b >= GB ? String.format(Locale.US, "%.2f GB", (double) b / GB)
                : String.format(Locale.US, "%.1f MB", (double) b / MB);
    }

    private TextView text(LinearLayout parent, int sp) {
        TextView t = new TextView(this);
        t.setTextSize(sp);
        t.setPadding(0, 16, 0, 16);
        parent.addView(t);
        return t;
    }

    private RadioButton radio(RadioGroup group, String label) {
        RadioButton r = new RadioButton(this);
        r.setId(View.generateViewId());
        r.setText(label);
        group.addView(r);
        return r;
    }

    private Button button(LinearLayout parent, String label, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setOnClickListener(l);
        parent.addView(b);
        return b;
    }
}
