package com.example.cn.crawler;

/** Minimal async callback (avoids depending on a specific future library). */
public interface ResultCallback<T> {
    void onResult(T value, String error);
}
