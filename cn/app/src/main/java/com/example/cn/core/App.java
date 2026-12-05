package com.example.cn.core;

import android.app.Application;

import com.example.cn.data.GraphStore;

/**
 * Process level wiring: settings, storage and the first-run sample library.
 * Kept intentionally small — all state that matters is owned by fragments or the store.
 */
public final class App extends Application {

    private static App instance;
    private GraphStore store;

    public static App get() {
        return instance;
    }

    public static GraphStore store() {
        return instance == null ? null : instance.store;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        Settings.init(this);
        RunService.get().bind(this);
        store = new GraphStore(this);
        store.seedSamplesIfEmpty();
        RunLog.sys("boot", "应用启动 · 抓取方式=" + Backend.mode()
                + " · 流程数=" + store.all().size());
        pruneTmpArtifacts();
    }

    /**
     * A run can be killed mid-export. The store already writes through .tmp files; drop any
     * leftovers so a later import/share never sees a truncated csv.
     */
    private void pruneTmpArtifacts() {
        java.io.File[] files = store.exportDir().listFiles((d, n) -> n.endsWith(".tmp"));
        if (files == null) {
            return;
        }
        for (java.io.File f : files) {
            if (f.delete()) {
                RunLog.debug("boot", "清掉了过期的导出文件 " + f.getName());
            }
        }
    }
}
