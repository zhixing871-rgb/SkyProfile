package com.skyprofile;

/** 界面语言：/pvfconfig lang cn|en */
public final class L {
    private L() {}

    public static String t(String cn, String en) {
        return "en".equals(Config.get().lang) ? en : cn;
    }
}
