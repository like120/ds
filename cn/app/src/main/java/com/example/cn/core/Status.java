package com.example.cn.core;

/**
 * 把运行记录里的英文状态值翻成给人看的中文。
 *
 * <p>存进 json 里的值仍然是 {@code ok / error / aborted}，只是界面显示中文，
 * 这样老记录还能读，导出的文件也不会变。
 */
public final class Status {

    private Status() {
    }

    public static String label(String status) {
        if (status == null) {
            return "未知";
        }
        switch (status) {
            case "ok":
            case "done":
            case "complete":
            case "finished":
                return "成功";
            case "error":
            case "failed":
                return "出错";
            case "aborted":
            case "stopped":
                return "已停止";
            case "running":
                return "运行中";
            case "empty":
                return "空的";
            default:
                return status;
        }
    }
}
