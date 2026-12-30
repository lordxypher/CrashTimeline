package com.example.myapplication.crashlab;

interface IShellExecutor {
    void destroy() = 16777114;
    String execArgv(in String[] argv) = 1;
    int getUid() = 2;
}
