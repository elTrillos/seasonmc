package com.strillos.cyclemc.api;

/**
 * Minimal JSON writer.
 *
 * Paper makes no guarantee about which JSON library sits on the plugin
 * classpath, and shading one in for four fixed-shape payloads would be a lot
 * of jar for very little. These builders are append-only and do their own
 * escaping, which is the only part that actually needs care: cycle names and
 * login messages come from config and can hold quotes, backslashes and the
 * section sign.
 *
 * Not thread-safe. Every instance is built and discarded inside a single
 * snapshot pass on the main thread.
 */
public final class Json {

    private final StringBuilder sb = new StringBuilder(256);
    private boolean first = true;

    private Json(char open) {
        sb.append(open);
    }

    public static Json obj() { return new Json('{'); }
    public static Json arr() { return new Json('['); }

    // -----------------------------------------------------------------------
    // Object entries
    // -----------------------------------------------------------------------

    public Json put(String k, String v) {
        key(k);
        if (v == null) sb.append("null");
        else sb.append('"').append(esc(v)).append('"');
        return this;
    }

    public Json put(String k, long v)    { key(k); sb.append(v);      return this; }
    public Json put(String k, boolean v) { key(k); sb.append(v);      return this; }
    public Json put(String k, double v)  { key(k); sb.append(num(v)); return this; }

    /** Embeds an already-serialised object or array under {@code k}. */
    public Json putRaw(String k, String rawJson) {
        key(k);
        sb.append(rawJson == null ? "null" : rawJson);
        return this;
    }

    // -----------------------------------------------------------------------
    // Array elements
    // -----------------------------------------------------------------------

    /** Appends an already-serialised element. */
    public Json add(String rawJson) {
        comma();
        sb.append(rawJson == null ? "null" : rawJson);
        return this;
    }

    public Json addNum(long v) {
        comma();
        sb.append(v);
        return this;
    }

    // -----------------------------------------------------------------------
    // Terminators
    // -----------------------------------------------------------------------

    public String endObj() { return sb.append('}').toString(); }
    public String endArr() { return sb.append(']').toString(); }

    // -----------------------------------------------------------------------
    // Internals
    // -----------------------------------------------------------------------

    private void comma() {
        if (first) first = false;
        else sb.append(',');
    }

    private void key(String k) {
        comma();
        sb.append('"').append(esc(k)).append("\":");
    }

    /**
     * JSON has no literal for NaN or the infinities, so a bad reading becomes
     * null rather than a document the client cannot parse at all.
     */
    private static String num(double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return "null";
        return Double.toString(v);
    }

    /** Rounds to two decimals - TPS and MSPT are noise past that. */
    public static double round2(double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return v;
        return Math.round(v * 100.0) / 100.0;
    }

    private static String esc(String s) {
        StringBuilder out = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"'  -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                default   -> {
                    if (c < 0x20) out.append(String.format("\\u%04x", (int) c));
                    else out.append(c);
                }
            }
        }
        return out.toString();
    }
}
