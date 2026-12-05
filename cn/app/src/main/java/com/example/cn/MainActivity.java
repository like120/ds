package com.example.cn;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.GravityCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.fragment.app.Fragment;
import androidx.navigation.NavController;
import androidx.navigation.fragment.NavHostFragment;
import androidx.navigation.ui.AppBarConfiguration;
import androidx.navigation.ui.NavigationUI;

import com.example.cn.core.App;
import com.example.cn.core.Backend;
import com.example.cn.core.Fmt;
import com.example.cn.core.RunLog;
import com.example.cn.core.RunService;
import com.example.cn.databinding.ActivityMainBinding;
import com.example.cn.data.GraphStore;
import com.example.cn.ui.live.LiveScopeFragment;
import com.example.cn.ui.web.BrowserActivity;
import com.google.android.material.bottomsheet.BottomSheetDialog;

import org.json.JSONObject;

import java.util.Locale;

/**
 * Command shell: drawer navigation, status ticker, backend pill and the global run
 * indicator. All feature screens are fragments hosted below the custom top bar.
 */
public class MainActivity extends AppCompatActivity {

    private ActivityMainBinding b;
    private NavController nav;
    private AppBarConfiguration appBar;
    private final Handler clock = new Handler(Looper.getMainLooper());
    private long bootAt;
    private String lastTick = "fabric idle · agents ready";

    /**
     * 隐藏顶部系统状态栏（时间/电量那一条），把整块屏幕留给界面。
     *
     * <p>只藏状态栏，保留底部手势条——藏掉会让人找不到"返回"。从屏幕顶部往下拉
     * 仍能临时看到状态栏，否则用户会以为手机卡死了。</p>
     */
    private void hideStatusBar() {
        WindowCompat.setDecorFitsSystemWindows(getWindow(), true);
        WindowInsetsControllerCompat c =
                WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        c.hide(WindowInsetsCompat.Type.statusBars());
        c.setSystemBarsBehavior(
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            // 从别的界面回来、或者下拉看过状态栏之后，重新藏起来
            WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView())
                    .hide(WindowInsetsCompat.Type.statusBars());
        }
    }

    private final RunService.Observer observer = new RunService.Observer() {
        @Override
        public void onStarted(com.example.cn.crawler.Graph graph, com.example.cn.data.RunRecord record) {
            setTicker("run " + record.id + " · " + Fmt.clip(graph.name, 34) + " · started", 0xFF22D3EE);
        }

        @Override
        public void onProgress(int done, int total, String message, int rows, int pages) {
            setTicker("node " + done + "/" + total + " · " + Fmt.clip(message, 26)
                    + " · rows=" + rows + " · pages=" + pages, 0xFF2EE6A8);
        }

        @Override
        public void onFinished(com.example.cn.data.RunRecord record) {
            setTicker("run " + record.id + " · " + record.status.toUpperCase(Locale.US)
                            + " · " + record.rows + " rows · " + Fmt.ms(record.durationMs()),
                    record.errors > 0 ? 0xFFFFB020 : 0xFF2EE6A8);
            refreshDrawerStats();
        }
    };

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            long up = (System.currentTimeMillis() - bootAt) / 1000;
            b.tickerClock.setText(String.format(Locale.US, "%02d:%02d:%02d",
                    up / 3600, (up / 60) % 60, up % 60));
            clock.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        hideStatusBar();
        b = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(b.getRoot());
        if (com.example.cn.core.Settings.flag(com.example.cn.core.Settings.K_KEEP_SCREEN, true)) {
            getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        bootAt = System.currentTimeMillis();

        NavHostFragment host = (NavHostFragment)
                getSupportFragmentManager().findFragmentById(R.id.nav_host_fragment_content_main);
        if (host == null) {
            return;
        }
        nav = host.getNavController();
        appBar = new AppBarConfiguration.Builder(
                R.id.nav_home, R.id.nav_live, R.id.nav_runs, R.id.nav_gallery,
                R.id.nav_scripts, R.id.nav_slideshow, R.id.nav_settings)
                .setOpenableLayout(b.drawerLayout)
                .build();
        // menu item ids mirror navigation destination ids, so NavigationUI wires selection,
        // back stack and drawer closing for us
        NavigationUI.setupWithNavController(b.navView, nav);

        nav.addOnDestinationChangedListener((controller, destination, args) -> {
            int id = destination.getId();
            if (id == R.id.nav_home) {
                b.brandSub.setText(R.string.deck_subtitle);
            } else if (id == R.id.nav_live) {
                b.brandSub.setText(R.string.sub_live);
            } else if (id == R.id.nav_gallery) {
                b.brandSub.setText(R.string.sub_studio);
            } else if (id == R.id.nav_runs) {
                b.brandSub.setText(R.string.sub_runs);
            } else if (id == R.id.nav_scripts) {
                b.brandSub.setText(R.string.sub_scripts);
            } else if (id == R.id.nav_slideshow) {
                b.brandSub.setText(R.string.sub_stats);
            } else if (id == R.id.nav_settings) {
                b.brandSub.setText(R.string.sub_settings);
            }
        });

        b.btnMenu.setOnClickListener(v -> b.drawerLayout.openDrawer(GravityCompat.START));
        b.btnScope.setOnClickListener(v -> {
            if (nav.getCurrentDestination() != null
                    && nav.getCurrentDestination().getId() == R.id.nav_live) {
                switchTo(R.id.nav_home);
            } else {
                switchTo(R.id.nav_live);
            }
        });
        b.btnRun.setOnClickListener(v -> {
            GraphStore st = App.store();
            java.util.List<com.example.cn.crawler.Graph> all = st == null ? null : st.all();
            launchSheet(all == null || all.isEmpty() ? null : all.get(0));
        });
        b.btnOverflow.setOnClickListener(v -> openOverflowSheet());
        b.pillWall.setOnClickListener(v -> {
            GraphStore st = App.store();
            java.util.List<com.example.cn.crawler.Graph> all = st == null ? null : st.all();
            com.example.cn.ui.wall.WallActivity.open(this,
                    all == null || all.isEmpty() ? null : all.get(0).id);
        });
        b.pillBackend.setOnClickListener(v -> {
            Backend.toggle();
            com.example.cn.core.Settings.setBackend(Backend.mode());
            refreshBackendPill();
            setTicker("crawl backend switched to " + Backend.mode().toUpperCase(Locale.US),
                    0xFF9BE22D);
        });

        askForNotificationPermission();
        clock.post(tick);
        RunService.get().observe(observer);
        refreshBackendPill();
        refreshDrawerStats();
        handleIntent(getIntent());
        RunLog.sys("shell", "command deck ready");
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleIntent(intent);
    }

    private void handleIntent(Intent intent) {
        if (intent == null || intent.getData() == null) {
            return;
        }
        String url = intent.getData().toString();
        if (url.startsWith("http")) {
            RunLog.net("shell", "external url → live scope · " + Fmt.clip(url, 90));
            BrowserActivity.open(this, url);
        }
    }

    private void refreshBackendPill() {
        boolean web = Backend.webview();
        b.pillBackend.setText(web ? R.string.settings_backend_webview : R.string.settings_backend_headless);
        b.pillBackend.setBackgroundResource(web ? R.drawable.bg_tag_rose : R.drawable.bg_tag_mint);
        b.pillBackend.setTextColor(web ? 0xFFFF2D95 : 0xFF2EE6A8);
    }

    /**
     * Android 13+ needs an explicit grant before the crawl foreground service can post its
     * progress notification; without it the service still runs but stays silent.
     */
    private void askForNotificationPermission() {
        if (android.os.Build.VERSION.SDK_INT < 33) {
            return;
        }
        if (checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            return;
        }
        requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 41);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @androidx.annotation.NonNull String[] permissions,
                                           @androidx.annotation.NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 41) {
            boolean granted = grantResults.length > 0
                    && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED;
            RunLog.info("shell", granted ? "crawl notifications enabled"
                    : "crawl notifications declined · progress stays in-app");
        }
    }

    public void refreshDrawerStats() {
        GraphStore store = App.store();
        if (store == null || b == null || isFinishing() || isDestroyed()) {
            return;
        }
        JSONObject agg = store.aggregate();
        View header = b.navView.getHeaderView(0);
        if (header != null) {
            android.widget.TextView runs = header.findViewById(R.id.hdr_runs);
            android.widget.TextView rows = header.findViewById(R.id.hdr_rows);
            android.widget.TextView pages = header.findViewById(R.id.hdr_pages);
            runs.setText(Fmt.num(agg.optInt("runs")));
            rows.setText(Fmt.num(agg.optInt("rows")));
            pages.setText(Fmt.num(agg.optInt("pages")));
        }
    }

    public void setTicker(String message, int color) {
        if (b == null) {
            return;
        }
        lastTick = message;
        b.tickerText.setText(message);
        b.tickerText.setTextColor(color);
        b.tickerDot.setBackgroundResource(color == 0xFFFFB020 ? R.drawable.bg_dot_amber : R.drawable.bg_circle_dot);
    }

    public void switchTo(int destinationId) {
        if (nav == null) {
            return;
        }
        if (nav.getCurrentDestination() != null && nav.getCurrentDestination().getId() != destinationId) {
            nav.navigate(destinationId);
        }
        b.drawerLayout.closeDrawer(GravityCompat.START);
    }

    // ------------------------------------------------------------------ sheets

    public void launchSheet(com.example.cn.crawler.Graph preset) {
        BottomSheetDialog d = new BottomSheetDialog(this);
        View v = getLayoutInflater().inflate(R.layout.sheet_run, null);
        d.setContentView(v);
        GraphStore store = App.store();
        com.example.cn.crawler.Graph fallback = preset;
        if (fallback == null) {
            java.util.List<com.example.cn.crawler.Graph> all = store == null ? null : store.all();
            fallback = all == null || all.isEmpty() ? null : all.get(0);
        }
        final com.example.cn.crawler.Graph[] target = {fallback};

        android.widget.TextView name = v.findViewById(R.id.run_sheet_name);
        android.widget.TextView url = v.findViewById(R.id.run_sheet_url);
        android.widget.TextView meta = v.findViewById(R.id.run_sheet_meta);
        View backendRow = v.findViewById(R.id.run_sheet_backend);
        android.widget.TextView backendTv = v.findViewById(R.id.run_sheet_backend_value);

        if (target[0] != null) {
            name.setText(target[0].name);
            url.setText(target[0].startUrlResolved());
            meta.setText(target[0].nodes.size() + " nodes · " + target[0].summary());
        }
        backendTv.setText(Backend.mode().toUpperCase(Locale.US));
        backendRow.setOnClickListener(view -> {
            Backend.toggle();
            com.example.cn.core.Settings.setBackend(Backend.mode());
            backendTv.setText(Backend.mode().toUpperCase(Locale.US));
            refreshBackendPill();
        });

        v.findViewById(R.id.run_sheet_pick).setOnClickListener(view -> {
            d.dismiss();
            switchTo(R.id.nav_gallery);
        });

        v.findViewById(R.id.run_sheet_start).setOnClickListener(view -> {
            d.dismiss();
            if (target[0] == null) {
                setTicker("no pipeline available", 0xFFFF4D6D);
                return;
            }
            if (RunService.get().isRunning()) {
                setTicker("a crawl is already running", 0xFFFFB020);
                return;
            }
            if (Backend.webview()) {
                BrowserActivity.runPipeline(this, target[0]);
            } else {
                RunService.get().start(target[0], null, false);
                switchTo(R.id.nav_runs);
            }
        });
        d.show();
    }

    private void openOverflowSheet() {
        BottomSheetDialog d = new BottomSheetDialog(this);
        View v = getLayoutInflater().inflate(R.layout.sheet_overflow, null);
        d.setContentView(v);
        v.findViewById(R.id.ov_clear_log).setOnClickListener(view -> {
            RunLog.clear();
            setTicker("event log cleared", 0xFF6A8399);
            d.dismiss();
        });
        v.findViewById(R.id.ov_settings).setOnClickListener(view -> {
            d.dismiss();
            switchTo(R.id.nav_settings);
        });
        v.findViewById(R.id.ov_docs).setOnClickListener(view -> {
            d.dismiss();
            BrowserActivity.open(this,
                    "https://quotes.toscrape.com/");
        });
        v.findViewById(R.id.ov_about).setOnClickListener(view -> {
            d.dismiss();
            showAbout();
        });
        v.findViewById(R.id.ov_exit_run).setOnClickListener(view -> {
            RunService.get().abort();
            d.dismiss();
        });
        d.show();
        refreshDrawerStats();
    }

    private void showAbout() {
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle(R.string.about_title)
                .setMessage(getString(R.string.about_body) + "\n\n"
                        + getString(R.string.about_lines) + "\n\n"
                        + getString(R.string.about_tail)
                        + (Backend.webview() ? getString(R.string.settings_backend_webview)
                        : getString(R.string.settings_backend_headless)))
                .setPositiveButton(R.string.d_close, null)
                .show();
    }

    // ------------------------------------------------------------------ nav

    @Override
    public void onBackPressed() {
        if (b == null) {
            super.onBackPressed();
            return;
        }
        if (b.drawerLayout.isDrawerOpen(GravityCompat.START)) {
            b.drawerLayout.closeDrawer(GravityCompat.START);
            return;
        }
        Fragment current = getSupportFragmentManager()
                .findFragmentById(R.id.nav_host_fragment_content_main);
        if (current instanceof LiveScopeFragment
                && ((LiveScopeFragment) current).handleBack()) {
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        clock.removeCallbacks(tick);
        RunService.get().unobserve(observer);
        super.onDestroy();
    }
}
