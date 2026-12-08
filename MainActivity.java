package com.snoekie.launcher;

import android.animation.ValueAnimator;
import android.app.AlertDialog;
import android.content.ContentUris;
import android.database.Cursor;
import android.hardware.camera2.CameraManager;
import android.provider.CalendarContract;
import java.util.Calendar;
import java.util.LinkedHashMap;
import java.util.Map;
import android.app.Activity;
import android.app.ActivityOptions;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.AdaptiveIconDrawable;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowInsets;
import android.view.animation.OvershootInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * SnoekieLauncher v2.1 - classic iOS 16-inspired home screen.
 * Original Android launcher; not Apple's iOS or proprietary system software.
 * Plain Android SDK, no third-party dependencies.
 */
public class MainActivity extends Activity {

    private static final int COLS = 4;
    private static final int ICON_DP = 60;
    private static final int MAX_DOCK = 4;

    private SharedPreferences prefs;
    private float density;
    private int screenW;

    private FrameLayout root, middle;
    private AuroraView aurora;
    private View scrim;
    private LinearLayout content, pagesRow, dots, dock, resultsCol;
    private SnapScroll pager;
    private ScrollView results;
    private LinearLayout searchPill;
    private EditText search;
    private LinearLayout widget;
    private TextView clock, date, batteryText;
    private BatteryView batteryView;
    private TextView dayNum, eventText, lockClock, lockDate;
    private FrameLayout lockView, folderOverlay;
    private boolean torchOn;
    private final ArrayList<Folder> folders = new ArrayList<>();

    private final ArrayList<AppInfo> apps = new ArrayList<>();
    private final ArrayList<String> dockPkgs = new ArrayList<>();
    private AppInfo firstResult;
    private boolean searching;
    private int blurNow;
    private int rowsFirst = 3, rowsOther = 5;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            updateClock();
            long now = System.currentTimeMillis();
            handler.postDelayed(this, 60000 - (now % 60000) + 50);
        }
    };

    // ------------------------------------------------------------------ lifecycle

    @Override public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("snoekie", MODE_PRIVATE);
        density = getResources().getDisplayMetrics().density;
        screenW = getResources().getDisplayMetrics().widthPixels;

        Window w = getWindow();
        w.setStatusBarColor(Color.TRANSPARENT);
        w.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 29) {
            w.setNavigationBarContrastEnforced(false);
            w.setStatusBarContrastEnforced(false);
        }
        if (Build.VERSION.SDK_INT >= 30) {
            w.setDecorFitsSystemWindows(false);
        } else {
            w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }

        float hDp = getResources().getDisplayMetrics().heightPixels / density;
        rowsOther = clamp((int) ((hDp - 270) / 96), 3, 6);
        rowsFirst = clamp((int) ((hDp - 270 - 170) / 96), 1, 5);

        buildUI();
        loadApps();
        loadDock();
        loadFolders();
        rebuildAll();

        if (Build.VERSION.SDK_INT >= 23 && !prefs.getBoolean("askedCal", false)
                && checkSelfPermission(android.Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            prefs.edit().putBoolean("askedCal", true).apply();
            requestPermissions(new String[]{android.Manifest.permission.READ_CALENDAR}, 7);
        }
        reg(screenReceiver, new IntentFilter(Intent.ACTION_SCREEN_OFF));
        reg(batteryReceiver, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        IntentFilter pf = new IntentFilter();
        pf.addAction(Intent.ACTION_PACKAGE_ADDED);
        pf.addAction(Intent.ACTION_PACKAGE_REMOVED);
        pf.addAction(Intent.ACTION_PACKAGE_REPLACED);
        pf.addDataScheme("package");
        reg(packageReceiver, pf);
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        super.onRequestPermissionsResult(code, perms, res);
        updateClock();
    }

    @Override protected void onResume() {
        super.onResume();
        handler.removeCallbacks(tick);
        handler.post(tick);
    }

    @Override protected void onPause() {
        handler.removeCallbacks(tick);
        super.onPause();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // Home button pressed while already on the launcher.
        closeOverlay();
        if (searching) setSearching(false);
        else pager.snap(0);
    }

    @Override public void onBackPressed() {
        if (folderOverlay != null) closeOverlay();
        else if (searching) setSearching(false);
        // A launcher never closes itself.
    }

    @Override protected void onDestroy() {
        handler.removeCallbacks(tick);
        try { unregisterReceiver(screenReceiver); } catch (Exception ignored) {}
        try { unregisterReceiver(batteryReceiver); } catch (Exception ignored) {}
        try { unregisterReceiver(packageReceiver); } catch (Exception ignored) {}
        super.onDestroy();
    }

    private void reg(BroadcastReceiver r, IntentFilter f) {
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(r, f, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(r, f);
    }

    // ------------------------------------------------------------------ UI

    private void buildUI() {
        root = new FrameLayout(this);
        root.setFocusable(true);
        root.setFocusableInTouchMode(true);

        aurora = new AuroraView(this);
        aurora.setVisibility(prefs.getBoolean("aurora", true) ? View.VISIBLE : View.GONE);
        root.addView(aurora, new FrameLayout.LayoutParams(-1, -1));

        scrim = new View(this);
        scrim.setBackgroundColor(0x66000000);
        scrim.setAlpha(0f);
        root.addView(scrim, new FrameLayout.LayoutParams(-1, -1));

        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        root.addView(content, new FrameLayout.LayoutParams(-1, -1));

        middle = new FrameLayout(this);
        content.addView(middle, new LinearLayout.LayoutParams(-1, 0, 1));

        pager = new SnapScroll(this);
        pagesRow = new LinearLayout(this);
        pagesRow.setOrientation(LinearLayout.HORIZONTAL);
        pager.addView(pagesRow, new FrameLayout.LayoutParams(-2, -1));
        pager.setOnScrollChangeListener((v, x, y, ox, oy) -> updateDots());
        middle.addView(pager, new FrameLayout.LayoutParams(-1, -1));

        results = new ScrollView(this);
        results.setVisibility(View.GONE);
        results.setVerticalScrollBarEnabled(false);
        resultsCol = new LinearLayout(this);
        resultsCol.setOrientation(LinearLayout.VERTICAL);
        resultsCol.setPadding(dp(8), dp(16), dp(8), dp(16));
        results.addView(resultsCol, new FrameLayout.LayoutParams(-1, -2));
        middle.addView(results, new FrameLayout.LayoutParams(-1, -1));

        dots = new LinearLayout(this);
        dots.setOrientation(LinearLayout.HORIZONTAL);
        dots.setGravity(Gravity.CENTER);
        content.addView(dots, lp(-1, dp(14), 0, dp(4), 0, dp(8)));

        // Search pill
        searchPill = new LinearLayout(this);
        searchPill.setOrientation(LinearLayout.HORIZONTAL);
        searchPill.setGravity(Gravity.CENTER);
        searchPill.setBackground(glass(18));
        searchPill.setPadding(dp(16), 0, dp(16), 0);
        searchPill.addView(new Magnifier(this), new LinearLayout.LayoutParams(dp(18), dp(18)));
        search = new EditText(this);
        search.setBackground(null);
        search.setSingleLine(true);
        search.setTextSize(16);
        search.setTextColor(Color.WHITE);
        search.setHint("Search");
        search.setHintTextColor(0xB3FFFFFF);
        search.setPadding(dp(8), 0, 0, 0);
        search.setGravity(Gravity.CENTER_VERTICAL);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        search.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        searchPill.addView(search, new LinearLayout.LayoutParams(0, -1, 1));
        content.addView(searchPill, lp(-1, dp(36), dp(96), 0, dp(96), dp(12)));

        search.setOnFocusChangeListener((v, has) -> { if (has) setSearching(true); });
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {
                if (!searching && s.length() > 0) setSearching(true);
                else if (searching) refreshResults(s.toString());
            }
            public void afterTextChanged(Editable e) {}
        });
        search.setOnEditorActionListener((v, action, ev) -> {
            if (firstResult != null) launch(firstResult, searchPill);
            return true;
        });

        // Dock
        dock = new LinearLayout(this);
        dock.setOrientation(LinearLayout.HORIZONTAL);
        dock.setGravity(Gravity.CENTER_VERTICAL);
        dock.setBackground(glass(34));
        dock.setPadding(dp(12), dp(12), dp(12), dp(12));
        dock.setMinimumHeight(dp(ICON_DP + 24));
        content.addView(dock, lp(-1, -2, dp(16), 0, dp(16), 0));

        widget = buildWidget();
        lockView = buildLock();
        root.addView(lockView, new FrameLayout.LayoutParams(-1, -1));
        lockView.setVisibility(View.GONE);

        root.setOnApplyWindowInsetsListener((v, ins) -> {
            int t, b;
            if (Build.VERSION.SDK_INT >= 30) {
                Insets sb = ins.getInsets(WindowInsets.Type.systemBars());
                Insets ime = ins.getInsets(WindowInsets.Type.ime());
                t = sb.top;
                b = Math.max(sb.bottom, ime.bottom);
            } else {
                t = ins.getSystemWindowInsetTop();
                b = ins.getSystemWindowInsetBottom();
            }
            content.setPadding(0, t + dp(8), 0, b + dp(8));
            return ins;
        });

        setContentView(root);
        root.requestFocus();
    }

    /** Two widgets for the first page: clock + battery (frosted) and calendar (white). */
    private LinearLayout buildWidget() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setBackground(glass(22));
        left.setPadding(dp(16), dp(14), dp(16), dp(14));
        clock = tv("9:41", 40, Color.WHITE);
        clock.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        clock.setIncludeFontPadding(false);
        left.addView(clock, new LinearLayout.LayoutParams(-2, -2));
        left.addView(new View(this), new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout bat = new LinearLayout(this);
        bat.setOrientation(LinearLayout.HORIZONTAL);
        bat.setGravity(Gravity.CENTER_VERTICAL);
        batteryText = tv("--%", 22, Color.WHITE);
        batteryText.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        batteryView = new BatteryView(this);
        bat.addView(batteryText, lp(-2, -2, 0, 0, dp(8), 0));
        bat.addView(batteryView, new LinearLayout.LayoutParams(dp(34), dp(16)));
        left.addView(bat, new LinearLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams la = new LinearLayout.LayoutParams(0, dp(150), 1);
        la.setMargins(0, 0, dp(8), 0);
        row.addView(left, la);

        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable white = new GradientDrawable();
        white.setColor(0xF2FFFFFF);
        white.setCornerRadius(dp(22));
        right.setBackground(white);
        right.setPadding(dp(16), dp(14), dp(16), dp(14));
        date = tv("", 13, 0xFFFF3B30);
        date.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        dayNum = tv("", 40, 0xFF1C1C1E);
        dayNum.setIncludeFontPadding(false);
        eventText = tv("No more events today", 13, 0xFF6B6B70);
        right.addView(date, new LinearLayout.LayoutParams(-2, -2));
        right.addView(dayNum, new LinearLayout.LayoutParams(-2, -2));
        right.addView(new View(this), new LinearLayout.LayoutParams(-1, 0, 1));
        right.addView(eventText, new LinearLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams ra = new LinearLayout.LayoutParams(0, dp(150), 1);
        ra.setMargins(dp(8), 0, 0, 0);
        row.addView(right, ra);
        return row;
    }

    /** Cosmetic lock-screen look-alike. The real Android lock screen cannot be replaced by an app. */
    private FrameLayout buildLock() {
        FrameLayout f = new FrameLayout(this);
        f.setBackgroundColor(0x33000000);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        lockDate = tv("", 20, 0xE6FFFFFF);
        lockDate.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        lockClock = tv("9:41", 92, Color.WHITE);
        lockClock.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        lockClock.setIncludeFontPadding(false);
        col.addView(lockDate, lp(-2, -2, 0, dp(90), 0, 0));
        col.addView(lockClock, lp(-2, -2, 0, dp(2), 0, 0));
        f.addView(col, new FrameLayout.LayoutParams(-1, -2));

        TextView torch = roundBtn("\uD83D\uDD26");
        torch.setOnClickListener(v -> {
            try {
                CameraManager cm = (CameraManager) getSystemService(CAMERA_SERVICE);
                torchOn = !torchOn;
                cm.setTorchMode(cm.getCameraIdList()[0], torchOn);
            } catch (Exception ex) { torchOn = false; }
        });
        FrameLayout.LayoutParams tl = new FrameLayout.LayoutParams(dp(50), dp(50), Gravity.BOTTOM | Gravity.START);
        tl.setMargins(dp(46), 0, 0, dp(64));
        f.addView(torch, tl);

        TextView cam = roundBtn("\uD83D\uDCF7");
        cam.setOnClickListener(v -> {
            try { startActivity(new Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)); } catch (Exception ignored) {}
        });
        FrameLayout.LayoutParams cl = new FrameLayout.LayoutParams(dp(50), dp(50), Gravity.BOTTOM | Gravity.END);
        cl.setMargins(0, 0, dp(46), dp(64));
        f.addView(cam, cl);

        TextView hint = tv("Swipe up to open", 13, 0xE6FFFFFF);
        FrameLayout.LayoutParams hl = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        hl.setMargins(0, 0, 0, dp(40));
        f.addView(hint, hl);
        View bar = new View(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xCCFFFFFF);
        bg.setCornerRadius(dp(3));
        bar.setBackground(bg);
        FrameLayout.LayoutParams bl = new FrameLayout.LayoutParams(dp(134), dp(5), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        bl.setMargins(0, 0, 0, dp(18));
        f.addView(bar, bl);

        final float[] down = new float[1];
        f.setOnTouchListener((v, ev) -> {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    down[0] = ev.getRawY();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    v.setTranslationY(Math.min(0f, ev.getRawY() - down[0]));
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (down[0] - ev.getRawY() > dp(120)) hideLock();
                    else v.animate().translationY(0).setDuration(200).start();
                    return true;
                default:
                    return true;
            }
        });
        return f;
    }

    private TextView roundBtn(String glyph) {
        TextView t = tv(glyph, 20, Color.WHITE);
        t.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(0x66000000);
        t.setBackground(g);
        return t;
    }

    private void showLock() {
        updateClock();
        lockView.animate().cancel();
        lockView.setTranslationY(0);
        lockView.setVisibility(View.VISIBLE);
        content.setVisibility(View.INVISIBLE);
        closeOverlay();
    }

    private void hideLock() {
        if (lockView.getVisibility() != View.VISIBLE) return;
        content.setVisibility(View.VISIBLE);
        lockView.animate().translationY(-lockView.getHeight()).setDuration(220).withEndAction(() -> {
            lockView.setVisibility(View.GONE);
            lockView.setTranslationY(0);
        }).start();
    }

    // ------------------------------------------------------------------ data

    private void loadApps() {
        apps.clear();
        PackageManager pm = getPackageManager();
        Intent intent = new Intent(Intent.ACTION_MAIN, null);
        intent.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> list = pm.queryIntentActivities(intent, 0);
        int px = dp(ICON_DP);
        ArrayList<String> seen = new ArrayList<>();
        for (ResolveInfo ri : list) {
            String pkg = ri.activityInfo.packageName;
            if (pkg.equals(getPackageName()) || seen.contains(pkg)) continue;
            try {
                String name = ri.loadLabel(pm).toString();
                Drawable d = ri.loadIcon(pm);
                boolean sys = (ri.activityInfo.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0
                        && (ri.activityInfo.applicationInfo.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0;
                int cat = Build.VERSION.SDK_INT >= 26 ? ri.activityInfo.applicationInfo.category : -1;
                long inst = 0;
                try { inst = pm.getPackageInfo(pkg, 0).firstInstallTime; } catch (Exception ignored2) {}
                apps.add(new AppInfo(name, pkg, makeIcon(d, px), sys, cat, inst));
                seen.add(pkg);
            } catch (Exception ignored) {}
        }
        Collections.sort(apps, (a, b) -> a.lower.compareTo(b.lower));
    }

    private AppInfo byPkg(String pkg) {
        for (AppInfo a : apps) if (a.pkg.equals(pkg)) return a;
        return null;
    }

    private void loadDock() {
        dockPkgs.clear();
        if (prefs.contains("dock")) {
            for (String p : prefs.getString("dock", "").split(",")) {
                if (!p.isEmpty() && byPkg(p) != null && !dockPkgs.contains(p)) dockPkgs.add(p);
            }
            return;
        }
        if (apps.isEmpty()) return;
        // First run: Phone, Messages, Browser, Camera when available.
        Intent[] probes = {
                new Intent(Intent.ACTION_DIAL),
                new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")),
                new Intent(Intent.ACTION_VIEW, Uri.parse("http://")),
                new Intent(MediaStore.ACTION_IMAGE_CAPTURE)
        };
        for (Intent probe : probes) {
            try {
                ResolveInfo ri = getPackageManager().resolveActivity(probe, PackageManager.MATCH_DEFAULT_ONLY);
                if (ri == null || ri.activityInfo == null) continue;
                String p = ri.activityInfo.packageName;
                if (byPkg(p) != null && !dockPkgs.contains(p) && dockPkgs.size() < MAX_DOCK) dockPkgs.add(p);
            } catch (Exception ignored) {}
        }
        for (AppInfo a : apps) {
            if (dockPkgs.size() >= MAX_DOCK) break;
            if (!dockPkgs.contains(a.pkg)) dockPkgs.add(a.pkg);
        }
        saveDock();
    }

    private void saveDock() {
        prefs.edit().putString("dock", TextUtils.join(",", dockPkgs)).apply();
    }

    private void loadFolders() {
        folders.clear();
        for (String line : prefs.getString("folders", "").split("\n")) {
            if (line.isEmpty()) continue;
            String[] kv = line.split("\t", -1);
            Folder f = new Folder(kv[0]);
            if (kv.length > 1) for (String p : kv[1].split(",")) if (!p.isEmpty() && !f.pkgs.contains(p)) f.pkgs.add(p);
            if (!f.pkgs.isEmpty()) folders.add(f);
        }
    }

    private void saveFolders() {
        StringBuilder sb = new StringBuilder();
        for (Folder f : folders) {
            if (f.pkgs.isEmpty()) continue;
            sb.append(f.name).append('\t').append(TextUtils.join(",", f.pkgs)).append('\n');
        }
        prefs.edit().putString("folders", sb.toString()).apply();
    }

    private Folder folderOf(String pkg) {
        for (Folder f : folders) if (f.pkgs.contains(pkg)) return f;
        return null;
    }

    private ArrayList<AppInfo> folderApps(Folder f) {
        ArrayList<AppInfo> out = new ArrayList<>();
        for (String p : f.pkgs) { AppInfo a = byPkg(p); if (a != null) out.add(a); }
        return out;
    }

    // ------------------------------------------------------------------ rendering

    private void rebuildAll() {
        buildPages();
        renderDock();
        if (searching) refreshResults(search.getText().toString());
    }

    private void buildPages() {
        int keep = pager.currentPage();
        if (widget.getParent() != null) ((ViewGroup) widget.getParent()).removeView(widget);
        pagesRow.removeAllViews();

        ArrayList<Object> list = new ArrayList<>();
        for (Folder f : folders) if (!folderApps(f).isEmpty()) list.add(f);
        for (AppInfo a : apps) if (!dockPkgs.contains(a.pkg) && folderOf(a.pkg) == null) list.add(a);

        int idx = 0, pageNo = 0;
        do {
            LinearLayout page = new LinearLayout(this);
            page.setOrientation(LinearLayout.VERTICAL);
            page.setPadding(dp(8), 0, dp(8), 0);
            page.setOnLongClickListener(v -> { v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); showHomeMenu(); return true; });
            boolean showW = prefs.getBoolean("widget", true);
            int rows = (pageNo == 0 && showW) ? rowsFirst : rowsOther;
            if (pageNo == 0 && showW) page.addView(widget, lp(-1, -2, dp(8), dp(4), dp(8), dp(12)));
            for (int r = 0; r < rows; r++) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                for (int c = 0; c < COLS; c++) {
                    if (idx < list.size()) {
                        Object o = list.get(idx++);
                        View cellView = (o instanceof Folder) ? folderCell((Folder) o) : appCell((AppInfo) o, true);
                        row.addView(cellView, new LinearLayout.LayoutParams(0, -1, 1));
                    }
                    else row.addView(new View(this), new LinearLayout.LayoutParams(0, -1, 1));
                }
                page.addView(row, new LinearLayout.LayoutParams(-1, 0, 1));
            }
            pagesRow.addView(page, new LinearLayout.LayoutParams(screenW, -1));
            pageNo++;
        } while (idx < list.size());

        pagesRow.addView(buildLibrary(), new LinearLayout.LayoutParams(screenW, -1));
        pageNo++;

        dots.removeAllViews();
        for (int i = 0; i < pageNo; i++) {
            View dot = new View(this);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(Color.WHITE);
            dot.setBackground(g);
            dots.addView(dot, lp(dp(7), dp(7), dp(4), 0, dp(4), 0));
        }
        pager.post(() -> { pager.scrollTo(Math.min(keep, pagesRow.getChildCount() - 1) * screenW, 0); updateDots(); });
    }

    private void updateDots() {
        int cur = pager.currentPage();
        for (int i = 0; i < dots.getChildCount(); i++) {
            dots.getChildAt(i).setAlpha(i == cur ? 1f : 0.35f);
        }
    }

    private void renderDock() {
        dock.removeAllViews();
        for (String p : dockPkgs) {
            AppInfo a = byPkg(p);
            if (a != null) dock.addView(appCell(a, false), new LinearLayout.LayoutParams(0, -2, 1));
        }
        dock.setVisibility(searching ? View.GONE : View.VISIBLE);
    }

    private View appCell(AppInfo app, boolean label) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER);

        ImageView iv = new ImageView(this);
        iv.setImageDrawable(new BitmapDrawable(getResources(), app.icon));
        iv.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), v.getWidth() * 0.2237f);
            }
        });
        iv.setClipToOutline(true);
        cell.addView(iv, new LinearLayout.LayoutParams(dp(ICON_DP), dp(ICON_DP)));

        if (label) {
            TextView t = tv(app.name, 11, Color.WHITE);
            t.setGravity(Gravity.CENTER);
            t.setMaxLines(1);
            t.setEllipsize(TextUtils.TruncateAt.END);
            t.setShadowLayer(dp(3), 0, dp(1), 0x99000000);
            cell.addView(t, lp(-1, -2, dp(2), dp(6), dp(2), 0));
        }
        cell.setOnClickListener(v -> launch(app, v));
        cell.setOnLongClickListener(v -> { v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); showAppMenu(v, app); return true; });
        pressable(cell);
        return cell;
    }

    private View folderCell(Folder f) {
        ArrayList<AppInfo> in = folderApps(f);
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER);
        FolderIcon fi = new FolderIcon(this, 3);
        fi.setIcons(in);
        cell.addView(fi, new LinearLayout.LayoutParams(dp(ICON_DP), dp(ICON_DP)));
        TextView t = tv(f.name, 11, Color.WHITE);
        t.setGravity(Gravity.CENTER);
        t.setMaxLines(1);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setShadowLayer(dp(3), 0, dp(1), 0x99000000);
        cell.addView(t, lp(-1, -2, dp(2), dp(6), dp(2), 0));
        cell.setOnClickListener(v -> showAppsOverlay(f.name, in));
        cell.setOnLongClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            ArrayList<Item> items = new ArrayList<>();
            items.add(new Item("Rename Folder", Color.WHITE, () -> askName("Rename Folder", f.name, nm -> { f.name = nm; saveFolders(); rebuildAll(); })));
            items.add(new Item("Remove Folder", 0xFFFF453A, () -> { folders.remove(f); saveFolders(); rebuildAll(); }));
            popup(v, items);
            return true;
        });
        pressable(cell);
        return cell;
    }

    private void showFolderPicker(AppInfo app) {
        ArrayList<Item> items = new ArrayList<>();
        for (Folder f : folders) {
            items.add(new Item(f.name, Color.WHITE, () -> { f.pkgs.add(app.pkg); saveFolders(); rebuildAll(); }));
        }
        items.add(new Item("New Folder...", 0xFF0A84FF, () -> askName("New Folder", "Folder", nm -> {
            Folder nf = new Folder(nm);
            nf.pkgs.add(app.pkg);
            folders.add(nf);
            saveFolders();
            rebuildAll();
        })));
        popup(null, items);
    }

    private void askName(String title, String initial, NameCb cb) {
        final EditText e = new EditText(this);
        e.setSingleLine(true);
        e.setText(initial);
        e.setSelection(initial.length());
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle(title)
                .setView(e)
                .setPositiveButton("OK", (d, which) -> {
                    String nm = e.getText().toString().trim().replace('\t', ' ').replace('\n', ' ');
                    if (!nm.isEmpty()) cb.got(nm);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void closeOverlay() {
        if (folderOverlay != null) {
            root.removeView(folderOverlay);
            folderOverlay = null;
        }
    }

    /** Frosted panel with a grid of apps, used for folders and App Library groups. */
    private void showAppsOverlay(String title, List<AppInfo> list) {
        closeOverlay();
        FrameLayout o = new FrameLayout(this);
        o.setBackgroundColor(0x99000000);
        o.setOnClickListener(v -> closeOverlay());

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable pbg = new GradientDrawable();
        pbg.setColor(0xCC3A3A40);
        pbg.setCornerRadius(dp(34));
        panel.setBackground(pbg);
        panel.setPadding(dp(12), dp(14), dp(12), dp(16));
        panel.setClickable(true);

        TextView t = tv(title, 22, Color.WHITE);
        t.setGravity(Gravity.CENTER);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        panel.addView(t, lp(-1, -2, 0, dp(2), 0, dp(12)));

        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < list.size(); i += 3) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < 3; c++) {
                if (i + c < list.size()) row.addView(appCell(list.get(i + c), true), new LinearLayout.LayoutParams(0, -1, 1));
                else row.addView(new View(this), new LinearLayout.LayoutParams(0, -1, 1));
            }
            col.addView(row, new LinearLayout.LayoutParams(-1, dp(96)));
        }
        sv.addView(col, new FrameLayout.LayoutParams(-1, -2));
        panel.addView(sv, new LinearLayout.LayoutParams(-1, -2));

        FrameLayout.LayoutParams pl = new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER);
        pl.setMargins(dp(20), dp(70), dp(20), dp(70));
        o.addView(panel, pl);
        root.addView(o, new FrameLayout.LayoutParams(-1, -1));
        folderOverlay = o;
        o.setAlpha(0f);
        o.animate().alpha(1f).setDuration(180).start();
    }

    private String categoryOf(AppInfo a) {
        switch (a.category) {
            case ApplicationInfo.CATEGORY_GAME: return "Games";
            case ApplicationInfo.CATEGORY_SOCIAL: return "Social";
            case ApplicationInfo.CATEGORY_AUDIO:
            case ApplicationInfo.CATEGORY_VIDEO: return "Entertainment";
            case ApplicationInfo.CATEGORY_IMAGE: return "Creativity";
            case ApplicationInfo.CATEGORY_NEWS: return "Reading";
            case ApplicationInfo.CATEGORY_MAPS: return "Travel";
            case ApplicationInfo.CATEGORY_PRODUCTIVITY: return "Productivity";
            default: return "Utilities";
        }
    }

    /** Last pager page: App Library with grouped tiles. */
    private View buildLibrary() {
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16), dp(8), dp(16), dp(16));

        TextView h = tv("App Library", 17, 0xE6FFFFFF);
        h.setGravity(Gravity.CENTER);
        h.setBackground(glass(14));
        h.setPadding(0, dp(11), 0, dp(11));
        h.setOnClickListener(v -> {
            search.requestFocus();
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.showSoftInput(search, 0);
        });
        col.addView(h, lp(-1, -2, 0, 0, 0, dp(14)));

        LinkedHashMap<String, ArrayList<AppInfo>> groups = new LinkedHashMap<>();
        ArrayList<AppInfo> sug = new ArrayList<>();
        for (String p : prefs.getString("recent", "").split(",")) {
            AppInfo a = p.isEmpty() ? null : byPkg(p);
            if (a != null && sug.size() < 12) sug.add(a);
        }
        if (!sug.isEmpty()) groups.put("Suggestions", sug);
        ArrayList<AppInfo> added = new ArrayList<>(apps);
        Collections.sort(added, (x, y) -> Long.compare(y.installed, x.installed));
        if (added.size() > 12) added = new ArrayList<>(added.subList(0, 12));
        if (!added.isEmpty()) groups.put("Recently Added", added);
        LinkedHashMap<String, ArrayList<AppInfo>> cats = new LinkedHashMap<>();
        for (AppInfo a : apps) {
            String k = categoryOf(a);
            ArrayList<AppInfo> l = cats.get(k);
            if (l == null) { l = new ArrayList<>(); cats.put(k, l); }
            l.add(a);
        }
        groups.putAll(cats);

        ArrayList<String> names = new ArrayList<>(groups.keySet());
        for (int i = 0; i < names.size(); i += 2) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < 2; c++) {
                LinearLayout.LayoutParams lpc = new LinearLayout.LayoutParams(0, -2, 1);
                lpc.setMargins(dp(8), dp(4), dp(8), dp(10));
                if (i + c < names.size()) {
                    String nm = names.get(i + c);
                    row.addView(libTile(nm, groups.get(nm)), lpc);
                } else {
                    row.addView(new View(this), lpc);
                }
            }
            col.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
        sv.addView(col, new FrameLayout.LayoutParams(-1, -2));
        return sv;
    }

    private View libTile(String name, ArrayList<AppInfo> list) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER_HORIZONTAL);
        FolderIcon fi = new FolderIcon(this, 2);
        fi.setIcons(list);
        cell.addView(fi, new LinearLayout.LayoutParams(-1, -2));
        TextView t = tv(name, 12, Color.WHITE);
        t.setGravity(Gravity.CENTER);
        t.setShadowLayer(dp(3), 0, dp(1), 0x99000000);
        cell.addView(t, lp(-1, -2, 0, dp(6), 0, 0));
        cell.setOnClickListener(v -> showAppsOverlay(name, list));
        pressable(cell);
        return cell;
    }

    // ------------------------------------------------------------------ search

    private void setSearching(boolean on) {
        if (on == searching) return;
        searching = on;
        if (on) {
            pager.setVisibility(View.GONE);
            dots.setVisibility(View.GONE);
            dock.setVisibility(View.GONE);
            results.setVisibility(View.VISIBLE);
            results.setAlpha(0f);
            results.animate().alpha(1f).setDuration(220).start();
            scrim.animate().alpha(1f).setDuration(220).start();
            blur(true);
            refreshResults(search.getText().toString());
        } else {
            search.setText("");
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(search.getWindowToken(), 0);
            root.requestFocus();
            results.setVisibility(View.GONE);
            pager.setVisibility(View.VISIBLE);
            dots.setVisibility(View.VISIBLE);
            dock.setVisibility(View.VISIBLE);
            scrim.animate().alpha(0f).setDuration(220).start();
            blur(false);
            firstResult = null;
        }
    }

    private void refreshResults(String q) {
        resultsCol.removeAllViews();
        String s = q.trim().toLowerCase(Locale.getDefault());
        ArrayList<AppInfo> m = new ArrayList<>();
        for (AppInfo a : apps) if (a.lower.contains(s)) m.add(a);
        Collections.sort(m, (a, b) -> {
            boolean x = a.lower.startsWith(s), y = b.lower.startsWith(s);
            if (x != y) return x ? -1 : 1;
            return a.lower.compareTo(b.lower);
        });
        firstResult = m.isEmpty() ? null : m.get(0);
        if (m.isEmpty()) {
            TextView e = tv("No Results", 17, 0xCCFFFFFF);
            e.setGravity(Gravity.CENTER);
            resultsCol.addView(e, lp(-1, -2, 0, dp(48), 0, 0));
            return;
        }
        for (int i = 0; i < m.size(); i += COLS) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < COLS; c++) {
                int k = i + c;
                if (k < m.size()) row.addView(appCell(m.get(k), true), new LinearLayout.LayoutParams(0, -1, 1));
                else row.addView(new View(this), new LinearLayout.LayoutParams(0, -1, 1));
            }
            resultsCol.addView(row, new LinearLayout.LayoutParams(-1, dp(100)));
        }
    }

    /** Blurs the wallpaper behind the window on Android 12+ (when the device allows it). */
    private void blur(boolean on) {
        if (Build.VERSION.SDK_INT < 31) return;
        try {
            ValueAnimator va = ValueAnimator.ofInt(blurNow, on ? 60 : 0);
            va.setDuration(250);
            va.addUpdateListener(a -> {
                blurNow = (int) a.getAnimatedValue();
                getWindow().setBackgroundBlurRadius(blurNow);
            });
            va.start();
        } catch (Exception ignored) {}
    }

    // ------------------------------------------------------------------ actions / menus

    private void launch(AppInfo app, View from) {
        try {
            Intent i = getPackageManager().getLaunchIntentForPackage(app.pkg);
            if (i == null) return;
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ArrayList<String> rec = new ArrayList<>();
            rec.add(app.pkg);
            for (String q : prefs.getString("recent", "").split(",")) {
                if (!q.isEmpty() && !q.equals(app.pkg) && rec.size() < 8) rec.add(q);
            }
            prefs.edit().putString("recent", TextUtils.join(",", rec)).apply();
            Bundle opts = ActivityOptions.makeScaleUpAnimation(from, 0, 0, from.getWidth(), from.getHeight()).toBundle();
            startActivity(i, opts);
            closeOverlay();
        } catch (Exception e) {
            Toast.makeText(this, "Couldn't open " + app.name, Toast.LENGTH_SHORT).show();
        }
    }

    private void showAppMenu(View anchor, AppInfo app) {
        ArrayList<Item> items = new ArrayList<>();
        if (dockPkgs.contains(app.pkg)) {
            items.add(new Item("Remove from Dock", Color.WHITE, () -> { dockPkgs.remove(app.pkg); saveDock(); rebuildAll(); }));
        } else if (dockPkgs.size() < MAX_DOCK) {
            items.add(new Item("Add to Dock", Color.WHITE, () -> { dockPkgs.add(app.pkg); saveDock(); rebuildAll(); }));
        }
        final Folder cur = folderOf(app.pkg);
        if (cur != null) {
            items.add(new Item("Remove from Folder", Color.WHITE, () -> {
                cur.pkgs.remove(app.pkg);
                if (cur.pkgs.isEmpty()) folders.remove(cur);
                saveFolders();
                closeOverlay();
                rebuildAll();
            }));
        } else {
            items.add(new Item("Add to Folder...", Color.WHITE, () -> showFolderPicker(app)));
        }
        items.add(new Item("App Info", Color.WHITE, () -> {
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + app.pkg)));
            } catch (Exception ignored) {}
        }));
        if (!app.system) {
            items.add(new Item("Uninstall", 0xFFFF453A, () -> {
                try {
                    startActivity(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + app.pkg)));
                } catch (Exception ignored) {}
            }));
        }
        popup(anchor, items);
    }

    private void showHomeMenu() {
        boolean au = prefs.getBoolean("aurora", true);
        ArrayList<Item> items = new ArrayList<>();
        items.add(new Item(au ? "Use System Wallpaper" : "Use Built-in Wallpaper", Color.WHITE, () -> {
            prefs.edit().putBoolean("aurora", !au).apply();
            aurora.setVisibility(!au ? View.VISIBLE : View.GONE);
        }));
        boolean classic = prefs.getBoolean("ios16", true);
        items.add(new Item(classic ? "Use Liquid Glass Style" : "Use iOS 16 Style", Color.WHITE, () -> {
            prefs.edit().putBoolean("ios16", !classic).apply();
            searchPill.setBackground(glass(18));
            dock.setBackground(glass(34));
        }));
        boolean sw = prefs.getBoolean("widget", true);
        items.add(new Item(sw ? "Hide Clock Widget" : "Show Clock Widget", Color.WHITE, () -> {
            prefs.edit().putBoolean("widget", !sw).apply();
            rebuildAll();
        }));
        items.add(new Item("Preview Lock Screen", Color.WHITE, () -> showLock()));
        final boolean ls = prefs.getBoolean("lockstyle", false);
        items.add(new Item(ls ? "Lock Style on Wake: On" : "Lock Style on Wake: Off", Color.WHITE,
                () -> prefs.edit().putBoolean("lockstyle", !ls).apply()));
        items.add(new Item("Reset Dock", Color.WHITE, () -> {
            prefs.edit().remove("dock").apply();
            loadDock();
            rebuildAll();
        }));
        popup(null, items);
    }

    private void popup(View anchor, List<Item> items) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xF0262629);
        bg.setCornerRadius(dp(20));
        bg.setStroke(Math.max(1, Math.round(density * 0.75f)), 0x33FFFFFF);
        col.setBackground(bg);
        col.setPadding(0, dp(6), 0, dp(6));

        final PopupWindow pw = new PopupWindow(col, dp(230), ViewGroup.LayoutParams.WRAP_CONTENT, true);
        pw.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        pw.setElevation(dp(16));
        for (int i = 0; i < items.size(); i++) {
            final Item it = items.get(i);
            if (i > 0) {
                View sep = new View(this);
                sep.setBackgroundColor(0x22FFFFFF);
                col.addView(sep, new LinearLayout.LayoutParams(-1, 1));
            }
            TextView t = new TextView(this);
            t.setText(it.label);
            t.setTextSize(17);
            t.setTextColor(it.color);
            t.setPadding(dp(20), dp(13), dp(20), dp(13));
            t.setOnClickListener(v -> { pw.dismiss(); it.run.run(); });
            col.addView(t, new LinearLayout.LayoutParams(-1, -2));
        }
        if (anchor != null) pw.showAsDropDown(anchor, (anchor.getWidth() - dp(230)) / 2, -dp(8));
        else pw.showAtLocation(root, Gravity.CENTER, 0, 0);
    }

    // ------------------------------------------------------------------ receivers

    private final BroadcastReceiver batteryReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent intent) {
            int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            int status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
            boolean charging = status == BatteryManager.BATTERY_STATUS_CHARGING
                    || status == BatteryManager.BATTERY_STATUS_FULL;
            int pct = scale > 0 ? Math.round(level * 100f / scale) : -1;
            if (batteryText != null) batteryText.setText(pct >= 0 ? pct + "%" : "--%");
            if (batteryView != null) batteryView.set(pct < 0 ? 0f : pct / 100f, charging);
        }
    };

    private final BroadcastReceiver screenReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent intent) {
            if (prefs.getBoolean("lockstyle", false)) showLock();
        }
    };

    private final BroadcastReceiver packageReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent intent) {
            loadApps();
            loadDock();
            rebuildAll();
        }
    };

    private void updateClock() {
        Date d = new Date();
        Locale loc = Locale.getDefault();
        String pattern = android.text.format.DateFormat.is24HourFormat(this) ? "HH:mm" : "h:mm";
        String t = new SimpleDateFormat(pattern, loc).format(d);
        clock.setText(t);
        lockClock.setText(t);
        date.setText(new SimpleDateFormat("EEEE", loc).format(d).toUpperCase(loc));
        dayNum.setText(new SimpleDateFormat("d", loc).format(d));
        lockDate.setText(new SimpleDateFormat("EEEE, d MMMM", loc).format(d));
        refreshEvents();
    }

    private void refreshEvents() {
        String msg = "No more events today";
        try {
            if (Build.VERSION.SDK_INT < 23
                    || checkSelfPermission(android.Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED) {
                long now = System.currentTimeMillis();
                Calendar end = Calendar.getInstance();
                end.set(Calendar.HOUR_OF_DAY, 23);
                end.set(Calendar.MINUTE, 59);
                end.set(Calendar.SECOND, 59);
                Uri.Builder b = CalendarContract.Instances.CONTENT_URI.buildUpon();
                ContentUris.appendId(b, now);
                ContentUris.appendId(b, end.getTimeInMillis());
                Cursor c = getContentResolver().query(b.build(),
                        new String[]{CalendarContract.Instances.TITLE}, null, null,
                        CalendarContract.Instances.BEGIN + " ASC");
                if (c != null) {
                    try {
                        int n = c.getCount();
                        if (n > 0 && c.moveToFirst()) {
                            String title = c.getString(0);
                            msg = (title == null || title.isEmpty() ? "Event" : title) + (n > 1 ? "\n+" + (n - 1) + " more" : "");
                        }
                    } finally { c.close(); }
                }
            } else {
                msg = "Calendar access off";
            }
        } catch (Exception ignored) {}
        eventText.setText(msg);
    }

    // ------------------------------------------------------------------ helpers

    private TextView tv(String value, float sp, int color) {
        TextView t = new TextView(this);
        t.setText(value);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        return t;
    }

    /** Translucent "liquid glass" surface: tint, soft sheen and a light rim. */
    private Drawable glass(float radiusDp) {
        float r = dp(radiusDp);
        boolean classic = prefs == null || prefs.getBoolean("ios16", true);
        GradientDrawable dim = new GradientDrawable();
        dim.setColor(classic ? 0x26000000 : 0x22000000);
        dim.setCornerRadius(r);
        GradientDrawable base = new GradientDrawable();
        // iOS 16-inspired dock/widgets use a calmer frosted surface; the
        // optional Liquid Glass preset keeps the original brighter treatment.
        base.setColor(classic ? 0x38FFFFFF : 0x2AFFFFFF);
        base.setCornerRadius(r);
        GradientDrawable sheen = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                classic
                        ? new int[]{0x35FFFFFF, 0x18FFFFFF, 0x06FFFFFF, 0x12FFFFFF}
                        : new int[]{0x59FFFFFF, 0x0DFFFFFF, 0x00FFFFFF, 0x1FFFFFFF});
        sheen.setCornerRadius(r);
        sheen.setStroke(Math.max(1, Math.round(density * 0.75f)), classic ? 0x55FFFFFF : 0x66FFFFFF);
        return new LayerDrawable(new Drawable[]{dim, base, sheen});
    }

    private void pressable(View v) {
        v.setOnTouchListener((view, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    view.animate().scaleX(.9f).scaleY(.9f).setDuration(90).start();
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    view.animate().scaleX(1f).scaleY(1f).setDuration(240)
                            .setInterpolator(new OvershootInterpolator(2f)).start();
                    break;
            }
            return false;
        });
    }

    /** Renders any icon as a full-bleed square so it can be clipped to an iOS-style squircle. */
    private Bitmap makeIcon(Drawable d, int s) {
        Bitmap b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        if (Build.VERSION.SDK_INT >= 26 && d instanceof AdaptiveIconDrawable) {
            AdaptiveIconDrawable a = (AdaptiveIconDrawable) d;
            int o = Math.round(s * 0.25f); // adaptive layers are 108dp, the visible area is 72dp
            Drawable bg = a.getBackground(), fg = a.getForeground();
            if (bg != null) { bg.setBounds(-o, -o, s + o, s + o); bg.draw(c); }
            else c.drawColor(0xFF3A3A3C);
            if (fg != null) { fg.setBounds(-o, -o, s + o, s + o); fg.draw(c); }
        } else {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setShader(new LinearGradient(0, 0, 0, s, 0xFFF6F6F8, 0xFFD9D9DE, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, s, s, p);
            int pad = Math.round(s * 0.14f);
            d.setBounds(pad, pad, s - pad, s - pad);
            d.draw(c);
        }
        return b;
    }

    private LinearLayout.LayoutParams lp(int w, int h, int l, int t, int r, int b) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.setMargins(l, t, r, b);
        return p;
    }

    private int dp(float n) { return Math.round(n * density); }
    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }

    // ------------------------------------------------------------------ small types

    static class Item {
        final String label; final int color; final Runnable run;
        Item(String l, int c, Runnable r) { label = l; color = c; run = r; }
    }

    interface NameCb { void got(String name); }

    static class Folder {
        String name; final ArrayList<String> pkgs = new ArrayList<>();
        Folder(String n) { name = n; }
    }

    /** Frosted tile showing a small grid of app icons (folders and App Library groups). */
    static class FolderIcon extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final Path clip = new Path();
        private final ArrayList<Bitmap> icons = new ArrayList<>();
        private final int cols;

        FolderIcon(Context c, int cols) { super(c); this.cols = cols; }

        void setIcons(List<AppInfo> l) {
            icons.clear();
            for (AppInfo a : l) { if (icons.size() >= cols * cols) break; icons.add(a.icon); }
            invalidate();
        }

        @Override protected void onMeasure(int w, int h) {
            int s = MeasureSpec.getSize(w);
            setMeasuredDimension(s, s);
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth();
            p.setStyle(Paint.Style.FILL);
            p.setColor(0x59FFFFFF);
            r.set(0, 0, w, w);
            c.drawRoundRect(r, w * 0.2237f, w * 0.2237f, p);
            float pad = w * 0.1f, gap = w * 0.04f;
            float cell = (w - 2 * pad - (cols - 1) * gap) / cols;
            for (int i = 0; i < icons.size(); i++) {
                float x = pad + (i % cols) * (cell + gap), y = pad + (i / cols) * (cell + gap);
                r.set(x, y, x + cell, y + cell);
                c.save();
                clip.reset();
                clip.addRoundRect(r, cell * 0.2237f, cell * 0.2237f, Path.Direction.CW);
                c.clipPath(clip);
                c.drawBitmap(icons.get(i), null, r, p);
                c.restore();
            }
        }
    }

    static class AppInfo {
        final String name, lower, pkg; final Bitmap icon; final boolean system;
        final int category; final long installed;
        AppInfo(String n, String p, Bitmap i, boolean sys, int cat, long inst) {
            name = n; lower = n.toLowerCase(Locale.getDefault()); pkg = p; icon = i; system = sys;
            category = cat; installed = inst;
        }
    }

    /** Horizontal pager that snaps to whole pages. */
    static class SnapScroll extends HorizontalScrollView {
        private boolean flung;

        SnapScroll(Context c) {
            super(c);
            setHorizontalScrollBarEnabled(false);
            setOverScrollMode(OVER_SCROLL_NEVER);
        }

        int pageCount() {
            View ch = getChildAt(0);
            int w = getWidth();
            return (ch == null || w == 0) ? 1 : Math.max(1, Math.round(ch.getWidth() / (float) w));
        }

        int currentPage() {
            int w = getWidth();
            return w == 0 ? 0 : Math.round(getScrollX() / (float) w);
        }

        void snap(int page) {
            page = Math.max(0, Math.min(pageCount() - 1, page));
            smoothScrollTo(page * getWidth(), 0);
        }

        @Override public void fling(int vx) {
            flung = true;
            float pos = getScrollX() / (float) Math.max(1, getWidth());
            int p;
            if (vx > 0) p = (int) Math.floor(pos + 0.02f) + 1;
            else p = (int) Math.ceil(pos - 0.02f) - 1;
            snap(p);
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            flung = false;
            boolean r = super.onTouchEvent(e);
            int a = e.getActionMasked();
            if ((a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) && !flung) snap(currentPage());
            return r;
        }
    }

    /** iOS-style battery glyph. */
    static class BatteryView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private float level = 1f;
        private boolean charging;

        BatteryView(Context c) { super(c); }

        void set(float l, boolean ch) { level = l; charging = ch; invalidate(); }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            float tip = h * 0.16f, bodyW = w - tip - 1f, stroke = Math.max(1f, h * 0.09f), pad = stroke + h * 0.06f;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(stroke);
            p.setColor(0x80FFFFFF);
            r.set(stroke / 2, stroke / 2, bodyW - stroke / 2, h - stroke / 2);
            c.drawRoundRect(r, h * 0.3f, h * 0.3f, p);

            p.setStyle(Paint.Style.FILL);
            p.setColor(0x66FFFFFF);
            r.set(bodyW + 1f, h * 0.35f, w, h * 0.65f);
            c.drawRoundRect(r, tip, tip, p);

            int fill = charging ? 0xFF30D158 : (level <= 0.2f ? 0xFFFF453A : Color.WHITE);
            p.setColor(fill);
            float inner = bodyW - pad * 2;
            r.set(pad, pad, pad + Math.max(h * 0.2f, inner * level), h - pad);
            c.drawRoundRect(r, h * 0.2f, h * 0.2f, p);

            if (charging) {
                Path b = new Path();
                float cx = bodyW / 2, cy = h / 2, s = h * 0.32f;
                b.moveTo(cx + s * 0.25f, cy - s);
                b.lineTo(cx - s * 0.55f, cy + s * 0.15f);
                b.lineTo(cx - s * 0.05f, cy + s * 0.15f);
                b.lineTo(cx - s * 0.25f, cy + s);
                b.lineTo(cx + s * 0.55f, cy - s * 0.15f);
                b.lineTo(cx + s * 0.05f, cy - s * 0.15f);
                b.close();
                p.setColor(0xFF0B3D1A);
                c.drawPath(b, p);
            }
        }
    }

    static class Magnifier extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        Magnifier(Context c) { super(c); }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth();
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(w * 0.11f);
            p.setColor(0xCCFFFFFF);
            c.drawCircle(w * 0.42f, w * 0.42f, w * 0.29f, p);
            c.drawLine(w * 0.64f, w * 0.64f, w * 0.88f, w * 0.88f, p);
        }
    }

    /** Colourful gradient backdrop, an alternative to the system wallpaper. */
    static class AuroraView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        AuroraView(Context c) { super(c); }

        @Override protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            p.setShader(new LinearGradient(0, 0, w, h,
                    new int[]{0xFF0F3BBF, 0xFF2D7BF0, 0xFF18B8C9}, null, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, p);
            blob(c, w * 0.10f, h * 0.12f, w * 0.95f, 0x0A2A9E, 0.60f);
            blob(c, w * 0.15f, h * 0.80f, w * 0.95f, 0xFFD93D, 0.78f);
            blob(c, w * 0.98f, h * 0.55f, w * 0.80f, 0x20D6C8, 0.60f);
            blob(c, w * 0.55f, h * 0.30f, w * 0.70f, 0xBFD8FF, 0.35f);
        }

        private void blob(Canvas c, float x, float y, float r, int rgb, float alpha) {
            int c0 = ((int) (alpha * 255) << 24) | rgb;
            p.setShader(new RadialGradient(x, y, r, c0, rgb, Shader.TileMode.CLAMP));
            c.drawCircle(x, y, r, p);
        }
    }
}
