package com.dumbos.launcher;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.ActivityOptions;
import android.app.ActivityTaskManager;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Bundle;
import android.os.Debug;
import android.os.UserHandle;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.ListView;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Pure Black & White OLED Text-Only Recents Task Switcher.
 * Opens in <5ms on the UI thread with cached app labels and asynchronous PSS RAM updates.
 */
public class RecentsActivity extends Activity {

    public static final String ACTION_TOGGLE_RECENTS = "com.dumbos.launcher.ACTION_TOGGLE_RECENTS";
    public static final String ACTION_SHOW_RECENTS = "com.dumbos.launcher.ACTION_SHOW_RECENTS";

    private static final ConcurrentHashMap<String, String> LABEL_CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Integer> MEM_CACHE_MB = new ConcurrentHashMap<>();
    private static final ExecutorService MEM_EXECUTOR = Executors.newSingleThreadExecutor();

    private static volatile WeakReference<RecentsActivity> sActiveRef;

    private static final class RecentItem {
        final int taskId;
        final String packageName;
        final String label;
        final Intent baseIntent;
        final boolean isRunning;
        int memoryMb;

        RecentItem(int taskId, String packageName, String label, Intent baseIntent,
                   boolean isRunning, int memoryMb) {
            this.taskId = taskId;
            this.packageName = packageName;
            this.label = label;
            this.baseIntent = baseIntent;
            this.isRunning = isRunning;
            this.memoryMb = memoryMb;
        }
    }

    private final List<RecentItem> recentItems = new ArrayList<>();
    private ArrayAdapter<RecentItem> adapter;
    private ListView listView;
    private TextView emptyView;
    private TextView ramInfoView;
    private TextView clearAllBtn;

    public static void finishIfActive() {
        WeakReference<RecentsActivity> ref = sActiveRef;
        RecentsActivity act = ref != null ? ref.get() : null;
        if (act != null && !act.isFinishing() && !act.isDestroyed()) {
            act.finish();
            act.overridePendingTransition(0, 0);
        }
    }

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(newBase);
        if (newBase != null) {
            Configuration orig = newBase.getResources().getConfiguration();
            Configuration override = new Configuration();
            boolean hasOverride = false;
            if (DisplayMetrics.DENSITY_DEVICE_STABLE > 0
                    && orig.densityDpi != DisplayMetrics.DENSITY_DEVICE_STABLE) {
                override.densityDpi = DisplayMetrics.DENSITY_DEVICE_STABLE;
                hasOverride = true;
            }
            float currentScale = orig.fontScale > 0f ? orig.fontScale : 1.0f;
            float clampedScale = Math.max(0.85f, Math.min(1.15f, currentScale));
            if (Math.abs(currentScale - clampedScale) > 0.01f) {
                override.fontScale = clampedScale;
                hasOverride = true;
            }
            if (hasOverride) {
                applyOverrideConfiguration(override);
            }
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        overridePendingTransition(0, 0);
        sActiveRef = new WeakReference<>(this);
        setContentView(R.layout.activity_recents);

        listView = findViewById(R.id.recents_list);
        emptyView = findViewById(R.id.recents_empty_view);
        ramInfoView = findViewById(R.id.recents_ram_info);
        clearAllBtn = findViewById(R.id.btn_clear_all);

        findViewById(R.id.btn_close_recents).setOnClickListener(v -> closeRecentsScreen());
        clearAllBtn.setOnClickListener(v -> clearAllTasks());

        adapter = new ArrayAdapter<RecentItem>(this, R.layout.item_recent_task, recentItems) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                View row = convertView != null
                        ? convertView
                        : LayoutInflater.from(getContext()).inflate(R.layout.item_recent_task, parent, false);

                RecentItem item = getItem(position);
                if (item == null) {
                    return row;
                }

                TextView nameTv = row.findViewById(R.id.recent_app_name);
                TextView metaTv = row.findViewById(R.id.recent_app_meta);
                TextView closeBtn = row.findViewById(R.id.btn_recent_close);

                nameTv.setText(item.label);
                StringBuilder meta = new StringBuilder();
                if (item.memoryMb > 0) {
                    meta.append("~").append(item.memoryMb).append(" MB");
                } else {
                    meta.append("Cached");
                }
                meta.append(item.isRunning ? "  •  Active" : "  •  Background");
                metaTv.setText(meta.toString());

                closeBtn.setOnClickListener(v -> removeSingleTask(item, false));
                return row;
            }
        };

        listView.setAdapter(adapter);
        listView.setOnItemClickListener((parent, view, position, id) -> {
            if (position >= 0 && position < recentItems.size()) {
                reopenTask(recentItems.get(position));
            }
        });
        listView.setOnItemLongClickListener((parent, view, position, id) -> {
            if (position >= 0 && position < recentItems.size()) {
                showTaskOptionsDialog(recentItems.get(position));
            }
            return true;
        });
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        // Because onStop() finishes RecentsActivity when leaving the screen,
        // onNewIntent is only invoked when RecentsActivity is already open on screen.
        if (intent != null && ACTION_TOGGLE_RECENTS.equals(intent.getAction())) {
            closeRecentsScreen();
            return;
        }
        loadRecentTasksFast();
    }

    @Override
    protected void onResume() {
        super.onResume();
        sActiveRef = new WeakReference<>(this);
        loadRecentTasksFast();
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (!isChangingConfigurations() && !isFinishing()) {
            finish();
            overridePendingTransition(0, 0);
        }
    }

    @Override
    public void onBackPressed() {
        closeRecentsScreen();
    }

    private void closeRecentsScreen() {
        finish();
        overridePendingTransition(0, 0);
    }

    private void loadRecentTasksFast() {
        recentItems.clear();
        PackageManager pm = getPackageManager();
        Set<String> seenPackages = new HashSet<>();

        List<ActivityManager.RecentTaskInfo> rawTasks = null;
        try {
            rawTasks = ActivityTaskManager.getInstance().getRecentTasks(
                    24, ActivityManager.RECENT_IGNORE_UNAVAILABLE, UserHandle.myUserId());
        } catch (Throwable ignored) {
        }

        if (rawTasks != null) {
            for (ActivityManager.RecentTaskInfo info : rawTasks) {
                if (info == null) {
                    continue;
                }
                String pkg = resolvePackageName(info);
                if (pkg == null || pkg.isEmpty()) {
                    continue;
                }
                if ("com.dumbos.launcher".equals(pkg)
                        || "com.android.systemui".equals(pkg)
                        || "com.android.launcher3".equals(pkg)) {
                    continue;
                }
                if (!seenPackages.add(pkg)) {
                    continue;
                }
                String label = resolveAppLabelCached(pm, pkg, info.baseIntent);
                Integer cachedMb = MEM_CACHE_MB.get(pkg);
                recentItems.add(new RecentItem(
                        info.taskId,
                        pkg,
                        label,
                        info.baseIntent,
                        info.isRunning,
                        cachedMb != null ? cachedMb : 0));
            }
        }

        adapter.notifyDataSetChanged();
        updateEmptyVisibility();
        refreshMemoryStatsAsync();
    }

    private void updateEmptyVisibility() {
        boolean isEmpty = recentItems.isEmpty();
        listView.setVisibility(isEmpty ? View.GONE : View.VISIBLE);
        emptyView.setVisibility(isEmpty ? View.VISIBLE : View.GONE);
        clearAllBtn.setVisibility(isEmpty ? View.GONE : View.VISIBLE);
    }

    private void refreshMemoryStatsAsync() {
        final Context appCtx = getApplicationContext();
        MEM_EXECUTOR.execute(() -> {
            ActivityManager am = appCtx.getSystemService(ActivityManager.class);
            if (am == null) {
                return;
            }
            long freeMb = -1L;
            long totalMb = -1L;
            try {
                ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                freeMb = mi.availMem / (1024L * 1024L);
                totalMb = mi.totalMem / (1024L * 1024L);
            } catch (Throwable ignored) {
            }

            Map<String, Integer> freshMap = queryPackageMemoryMb(am);
            MEM_CACHE_MB.clear();
            MEM_CACHE_MB.putAll(freshMap);

            final long fFree = freeMb;
            final long fTotal = totalMb;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                if (ramInfoView != null && fFree >= 0 && fTotal > 0) {
                    ramInfoView.setText(String.format(Locale.US,
                            "RAM: %d MB free / %d MB", fFree, fTotal));
                }
                boolean changed = false;
                for (RecentItem item : recentItems) {
                    Integer mbObj = freshMap.get(item.packageName);
                    int nextMb = mbObj != null ? mbObj : 0;
                    if (item.memoryMb != nextMb) {
                        item.memoryMb = nextMb;
                        changed = true;
                    }
                }
                if (changed) {
                    adapter.notifyDataSetChanged();
                }
            });
        });
    }

    private static Map<String, Integer> queryPackageMemoryMb(ActivityManager am) {
        Map<String, Integer> map = new HashMap<>();
        try {
            List<ActivityManager.RunningAppProcessInfo> procs = am.getRunningAppProcesses();
            if (procs == null || procs.isEmpty()) {
                return map;
            }
            int[] pids = new int[procs.size()];
            for (int i = 0; i < procs.size(); i++) {
                pids[i] = procs.get(i).pid;
            }
            Debug.MemoryInfo[] memInfos = am.getProcessMemoryInfo(pids);
            if (memInfos == null) {
                return map;
            }
            for (int i = 0; i < procs.size() && i < memInfos.length; i++) {
                ActivityManager.RunningAppProcessInfo proc = procs.get(i);
                Debug.MemoryInfo mi = memInfos[i];
                if (proc == null || proc.pkgList == null || mi == null) {
                    continue;
                }
                int pssMb = Math.max(1, Math.round(mi.getTotalPss() / 1024f));
                for (String p : proc.pkgList) {
                    Integer prev = map.get(p);
                    map.put(p, prev == null ? pssMb : prev + pssMb);
                }
            }
        } catch (Throwable ignored) {
        }
        return map;
    }

    private String resolvePackageName(ActivityManager.RecentTaskInfo info) {
        if (info.baseIntent != null && info.baseIntent.getComponent() != null) {
            return info.baseIntent.getComponent().getPackageName();
        }
        if (info.realActivity != null) {
            return info.realActivity.getPackageName();
        }
        if (info.topActivity != null) {
            return info.topActivity.getPackageName();
        }
        if (info.baseIntent != null && info.baseIntent.getPackage() != null) {
            return info.baseIntent.getPackage();
        }
        return null;
    }

    private String resolveAppLabelCached(PackageManager pm, String pkg, Intent baseIntent) {
        String cached = LABEL_CACHE.get(pkg);
        if (cached != null) {
            return cached;
        }
        String resolved = pkg;
        try {
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            CharSequence l = pm.getApplicationLabel(ai);
            if (l != null && l.length() > 0) {
                resolved = l.toString().trim();
            } else if (baseIntent != null) {
                ResolveInfo ri = pm.resolveActivity(baseIntent, 0);
                if (ri != null) {
                    CharSequence rl = ri.loadLabel(pm);
                    if (rl != null && rl.length() > 0) {
                        resolved = rl.toString().trim();
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        LABEL_CACHE.put(pkg, resolved);
        return resolved;
    }

    private void reopenTask(RecentItem item) {
        try {
            ActivityManager.resumeAppSwitches();
        } catch (Throwable ignored) {
        }
        try {
            ActivityOptions opts = ActivityOptions.makeBasic();
            ActivityTaskManager.getService().startActivityFromRecents(item.taskId, opts.toBundle());
            closeRecentsScreen();
            return;
        } catch (Throwable ignored) {
        }
        try {
            if (item.baseIntent != null) {
                Intent launch = new Intent(item.baseIntent);
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY);
                startActivity(launch);
            } else {
                Intent fallback = getPackageManager().getLaunchIntentForPackage(item.packageName);
                if (fallback != null) {
                    fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(fallback);
                }
            }
        } catch (Throwable ignored) {
        }
        closeRecentsScreen();
    }

    private void removeSingleTask(RecentItem item, boolean forceStop) {
        try {
            ActivityTaskManager.getInstance().removeTask(item.taskId);
        } catch (Throwable ignored) {
        }
        if (forceStop) {
            try {
                ActivityManager am = getSystemService(ActivityManager.class);
                if (am != null) {
                    am.forceStopPackage(item.packageName);
                }
            } catch (Throwable ignored) {
            }
        }
        MEM_CACHE_MB.remove(item.packageName);
        recentItems.remove(item);
        adapter.notifyDataSetChanged();
        updateEmptyVisibility();
        refreshMemoryStatsAsync();
    }

    private void clearAllTasks() {
        List<RecentItem> snapshot = new ArrayList<>(recentItems);
        recentItems.clear();
        adapter.notifyDataSetChanged();
        MEM_EXECUTOR.execute(() -> {
            for (RecentItem item : snapshot) {
                try {
                    ActivityTaskManager.getInstance().removeTask(item.taskId);
                } catch (Throwable ignored) {
                }
            }
            MEM_CACHE_MB.clear();
        });
        try {
            ActivityManager.resumeAppSwitches();
        } catch (Throwable ignored) {
        }
        try {
            Intent home = new Intent(Intent.ACTION_MAIN);
            home.addCategory(Intent.CATEGORY_HOME);
            home.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
            startActivity(home);
        } catch (Throwable ignored) {
        }
        closeRecentsScreen();
    }

    private void showTaskOptionsDialog(final RecentItem item) {
        String[] actions = new String[] {
                "Open",
                "Close Task",
                "Force Stop (Free RAM)",
                "App Info"
        };
        new AlertDialog.Builder(this, R.style.Theme_DumbOS_Dialog)
                .setTitle(item.label)
                .setItems(actions, (dialog, which) -> {
                    if (which == 0) {
                        reopenTask(item);
                    } else if (which == 1) {
                        removeSingleTask(item, false);
                    } else if (which == 2) {
                        removeSingleTask(item, true);
                    } else if (which == 3) {
                        try {
                            Intent info = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.parse("package:" + item.packageName));
                            info.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                            startActivity(info);
                        } catch (Throwable ignored) {
                        }
                    }
                })
                .show();
    }
}
