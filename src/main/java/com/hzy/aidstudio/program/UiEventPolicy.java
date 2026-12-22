package com.hzy.aidstudio.program;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Pure helpers for server-side UI event hardening: per-player token bucket, text cleanup and log escaping. */
public final class UiEventPolicy {
    public static final int RATE_BURST = 8;
    public static final int RATE_REFILL_TICKS = 4;
    public static final int LOG_MAX_CHARS = 320;

    private UiEventPolicy() {
    }

    /** Strips ASCII control characters (< 0x20 and 0x7F); printable Unicode is preserved. */
    public static String cleanText(String input) {
        if (input == null) return "";
        StringBuilder out = new StringBuilder(input.length());
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (c < 0x20 || c == 0x7F) continue;
            out.append(c);
        }
        return out.toString();
    }

    /** Escapes CR/LF/TAB and other ASCII control characters so one log message cannot forge extra lines. */
    public static String escapeForLog(String text) {
        return escapeForLog(text, LOG_MAX_CHARS);
    }

    public static String escapeForLog(String text, int maxChars) {
        if (text == null) return "";
        int limit = Math.max(1, maxChars);
        StringBuilder out = new StringBuilder(Math.min(text.length() + 8, limit + 4));
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            String piece;
            if (c == '\n') piece = "\\n";
            else if (c == '\r') piece = "\\r";
            else if (c == '\t') piece = "\\t";
            else if (c < 0x20 || c == 0x7F) piece = String.format("\\u%04x", (int) c);
            else piece = String.valueOf(c);
            if (out.length() + piece.length() > limit) {
                out.append('…');
                break;
            }
            out.append(piece);
        }
        return out.toString();
    }

    /**
     * Per-player token bucket. Capacity 8, one token refilled every 4 game ticks (~5/s sustained).
     * Callers acquire only after the existing session/distance checks pass.
     */
    public static final class RateLimiter {
        private static final class Bucket {
            double tokens;
            long lastTick;

            Bucket(double tokens, long lastTick) {
                this.tokens = tokens;
                this.lastTick = lastTick;
            }
        }

        private final Map<UUID, Bucket> buckets = new ConcurrentHashMap<>();

        public boolean tryAcquire(UUID playerId, long nowTick) {
            if (playerId == null) return false;
            Bucket bucket = buckets.computeIfAbsent(playerId, ignored -> new Bucket(RATE_BURST, nowTick));
            synchronized (bucket) {
                long elapsed = nowTick - bucket.lastTick;
                if (elapsed > 0) {
                    bucket.tokens = Math.min(RATE_BURST, bucket.tokens + (double) elapsed / RATE_REFILL_TICKS);
                    bucket.lastTick = nowTick;
                } else if (elapsed < 0) {
                    bucket.lastTick = nowTick;
                }
                if (bucket.tokens >= 1.0) {
                    bucket.tokens -= 1.0;
                    return true;
                }
                return false;
            }
        }

        public void remove(UUID playerId) {
            if (playerId != null) buckets.remove(playerId);
        }

        public void clear() {
            buckets.clear();
        }
    }
}
