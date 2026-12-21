package com.skyprofile.data;

public record Price(double value, Source source) {
    public enum Source { BZ, AH, NONE }

    public static final Price UNKNOWN = new Price(0, Source.NONE);

    public boolean known() { return source != Source.NONE && value > 0; }
}
