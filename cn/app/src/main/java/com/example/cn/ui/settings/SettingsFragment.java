package com.example.cn.ui.settings;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.example.cn.R;
import com.example.cn.core.App;
import com.example.cn.core.Backend;
import com.example.cn.core.Fmt;
import com.example.cn.core.RunLog;
import com.example.cn.core.Settings;
import com.example.cn.data.GraphStore;
import com.example.cn.databinding.FragmentSettingsBinding;

import org.json.JSONObject;

import java.io.File;
import java.util.Locale;

/** Backend selection, execution limits, instrumentation toggles and storage tools. */
public class SettingsFragment extends Fragment {

    private FragmentSettingsBinding b;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        b = FragmentSettingsBinding.inflate(inflater, container, false);
        return b.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        b.stBackendHeadless.setOnClickListener(v -> choose(Backend.HEADLESS));
        b.stBackendWebview.setOnClickListener(v -> choose(Backend.WEBVIEW));

        b.stMaxPages.setText(Integer.toString(Settings.num(Settings.K_MAX_PAGES,
                Settings.DEFAULT_MAX_PAGES)));
        b.stMaxRows.setText(Integer.toString(Settings.num(Settings.K_MAX_ROWS,
                Settings.DEFAULT_MAX_ROWS)));
        b.stDelay.setText(Integer.toString(Settings.num(Settings.K_DELAY,
                Settings.DEFAULT_DELAY_MS)));
        b.stKeepScreen.setChecked(Settings.flag(Settings.K_KEEP_SCREEN, true));
        b.stConsole.setChecked(Settings.flag(Settings.K_ADVANCED, true));
        b.stOverlay.setChecked(Settings.flag(Settings.K_HIGHLIGHT, true));
        b.stAllowUrl.setChecked(Settings.flag(Settings.K_ALLOW_FREE_URL, false));

        b.stMaxPages.setOnClickListener(v -> cycleLimit(Settings.K_MAX_PAGES, Settings.DEFAULT_MAX_PAGES,
                new int[]{20, 60, 120, 300}));
        b.stMaxRows.setOnClickListener(v -> cycleLimit(Settings.K_MAX_ROWS, Settings.DEFAULT_MAX_ROWS,
                new int[]{100, 400, 1000, 2000}));
        b.stDelay.setOnClickListener(v -> cycleLimit(Settings.K_DELAY, Settings.DEFAULT_DELAY_MS,
                new int[]{0, 250, 600, 1200}));
        b.stKeepScreen.setOnCheckedChangeListener((v, c) -> Settings.put(Settings.K_KEEP_SCREEN, c));
        b.stConsole.setOnCheckedChangeListener((v, c) -> Settings.put(Settings.K_ADVANCED, c));
        b.stOverlay.setOnCheckedChangeListener((v, c) -> Settings.put(Settings.K_HIGHLIGHT, c));
        b.stAllowUrl.setOnCheckedChangeListener((v, c) -> {
            Settings.put(Settings.K_ALLOW_FREE_URL, c);
            RunLog.sys("settings", c ? "已允许自己输入网址" : "地址栏已锁定");
        });

        b.stWipe.setOnClickListener(v -> confirm("WIPE RUN ARCHIVE",
                "Delete every stored run record? Graphs are kept.", () -> {
                    GraphStore st = App.store();
                    if (st == null) {
                        return;
                    }
                    int n = st.runs().size();
                    st.clearRuns();
                    int x = st.clearExports();
                    RunLog.warn("settings", n + " run records deleted · "
                            + x + " export artifacts removed");
                    bindStorage();
                }));

        b.stCookies.setOnClickListener(v -> {
            com.example.cn.webview.CrawlWebView.clearCookies();
            RunLog.ok("settings", "cookies cleared");
        });

        b.stReset.setOnClickListener(v -> confirm("RESET EVERYTHING",
                "Preferences return to defaults. Graphs and runs are untouched.", () -> {
                    Settings.reset();
                    refreshBackendUi();
                    RunLog.warn("settings", "preferences reset");
                }));

        refreshBackendUi();
        bindStorage();
    }

    private void choose(String mode) {
        Settings.setBackend(mode);
        refreshBackendUi();
        RunLog.sys("settings", "backend → " + mode.toUpperCase(Locale.US));
    }

    private void refreshBackendUi() {
        boolean web = Backend.webview();
        b.stHeadlessDot.setBackgroundColor(web ? 0xFF17293B : 0xFF2EE6A8);
        b.stWebviewDot.setBackgroundColor(web ? 0xFFFF2D95 : 0xFF17293B);
        b.stBackendHeadless.setBackgroundResource(web ? R.drawable.bg_inset : R.drawable.bg_panel_hot);
        b.stBackendWebview.setBackgroundResource(web ? R.drawable.bg_panel_hot : R.drawable.bg_inset);
    }

    private void cycleLimit(String key, int fallback, int[] steps) {
        int cur = Settings.num(key, fallback);
        int next = steps[0];
        for (int i = 0; i < steps.length; i++) {
            if (steps[i] == cur) {
                next = steps[(i + 1) % steps.length];
                break;
            }
        }
        Settings.put(key, next);
        if (Settings.K_MAX_PAGES.equals(key)) {
            b.stMaxPages.setText(Integer.toString(next));
        } else if (Settings.K_MAX_ROWS.equals(key)) {
            b.stMaxRows.setText(Integer.toString(next));
        } else {
            b.stDelay.setText(Integer.toString(next));
        }
        RunLog.debug("settings", key + " → " + next);
    }

    private void bindStorage() {
        GraphStore st = App.store();
        if (st == null) {
            return;
        }
        JSONObject agg = st.aggregate();
        long graphs = dirSize(st.graphDir());
        long runs = dirSize(st.runDir());
        long exports = dirSize(st.exportDir());
        long total = st.storageBytes();
        String text = "pipelines    " + agg.optInt("graphs") + " files · " + Fmt.bytes(graphs) + "\n"
                + "runs         " + agg.optInt("runs") + " files · " + Fmt.bytes(runs) + "\n"
                + "exports      " + Fmt.bytes(exports) + "\n"
                + "total        " + Fmt.bytes(total) + "\n"
                + "rows stored  " + agg.optInt("rows") + "\n"
                + "requests     " + agg.optInt("requests") + "\n"
                + "errors       " + agg.optInt("errors") + "\n"
                + "root         " + requireContext().getFilesDir().getAbsolutePath();
        b.stStorage.setText(text);
    }

    private long dirSize(File dir) {
        if (dir == null || !dir.exists()) {
            return 0;
        }
        File[] files = dir.listFiles();
        if (files == null) {
            return 0;
        }
        long sum = 0;
        for (File f : files) {
            sum += f.length();
        }
        return sum;
    }

    private void confirm(String title, String message, Runnable action) {
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(requireContext())
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton(R.string.d_confirm_yes, (d, w) -> action.run())
                .setNegativeButton(R.string.d_cancel, null)
                .show();
    }

    @Override
    public void onResume() {
        super.onResume();
        bindStorage();
    }
}
