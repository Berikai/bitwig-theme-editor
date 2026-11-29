package dev.berikai.BitwigTheme.runtime;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Shared, stat-gated in-memory cache for theme.bte injected into Bitwig Studio.
 * Must stay dependency-free and avoid inner/anonymous/lambda classes so it compiles
 * to a single ThemeCache.class file on Java 8+ bytecode.
 */
public final class ThemeCache {
    private static final long CHECK_INTERVAL_MS = 1000L;

    private static volatile Map<String, Integer> cachedColors = Collections.emptyMap();
    private static volatile boolean disableGradient = false;
    private static volatile long lastCheckMs = 0L;
    private static volatile String lastPath = null;

    private static long lastModified = Long.MIN_VALUE;
    private static long lastLength = -1L;
    private static final Object RELOAD_LOCK = new Object();

    private ThemeCache() {
    }

    public static Integer getColor(String themeFilePath, String colorName) {
        if (themeFilePath == null || colorName == null) {
            return null;
        }
        reloadIfNeeded(themeFilePath);
        return cachedColors.get(colorName);
    }

    public static boolean isGradientDisabled() {
        return disableGradient;
    }

    public static String patchSkslShader(String themeFilePath, String shaderName, String source) {
        if (themeFilePath == null || shaderName == null || source == null) {
            return source;
        }

        if (shaderName.contains("TunerDisplayShader")) {
            source = replaceSkslConstHalf3(source, "COL_BG_DARK", getColor(themeFilePath, "Tuner Background"));
            source = replaceSkslConstHalf3(source, "COL_TICK_DIM", getColor(themeFilePath, "Tuner Tick (Dim)"));
            source = replaceSkslConstHalf3(source, "COL_TICK_BRIGHT", getColor(themeFilePath, "Tuner Tick (Bright)"));
            source = replaceSkslConstHalf3(source, "COL_IN_TUNE", getColor(themeFilePath, "Tuner In Tune"));
            source = replaceSkslConstHalf3(source, "COL_CLOSE", getColor(themeFilePath, "Tuner Close"));
            source = replaceSkslConstHalf3(source, "COL_FAR", getColor(themeFilePath, "Tuner Far"));
            return source;
        }

        if (shaderName.contains("TunerHistoryShader")) {
            source = replaceSkslConstHalf3(source, "COL_IN_TUNE", getColor(themeFilePath, "Tuner In Tune"));
            source = replaceSkslConstHalf3(source, "COL_CLOSE", getColor(themeFilePath, "Tuner Close"));
            source = replaceSkslConstHalf3(source, "COL_FAR", getColor(themeFilePath, "Tuner Far"));
            return source;
        }

        return source;
    }

    private static String replaceSkslConstHalf3(String source, String constName, Integer argb) {
        if (argb == null) {
            return source;
        }
        String prefix = "const half3 " + constName;
        int start = source.indexOf(prefix);
        while (start >= 0) {
            int afterName = start + prefix.length();
            if (afterName < source.length()) {
                char nextChar = source.charAt(afterName);
                if (nextChar == ' ' || nextChar == '\t' || nextChar == '=') {
                    int lineEnd = source.indexOf('\n', afterName);
                    if (lineEnd < 0) {
                        lineEnd = source.length();
                    }
                    int eq = source.indexOf('=', afterName);
                    if (eq >= 0 && eq < lineEnd) {
                        int halfIdx = source.indexOf("half3(", eq);
                        if (halfIdx >= 0 && halfIdx < lineEnd) {
                            int closeIdx = source.indexOf(')', halfIdx + 6);
                            if (closeIdx >= 0 && closeIdx < lineEnd) {
                                return source.substring(0, halfIdx)
                                        + formatHalf3(argb.intValue())
                                        + source.substring(closeIdx + 1);
                            }
                        }
                    }
                }
            }
            start = source.indexOf(prefix, start + prefix.length());
        }
        return source;
    }

    private static String formatHalf3(int argb) {
        float r = ((argb >> 16) & 0xFF) / 255.0f;
        float g = ((argb >> 8) & 0xFF) / 255.0f;
        float b = (argb & 0xFF) / 255.0f;
        return String.format(Locale.ROOT, "half3(%.4f, %.4f, %.4f)", r, g, b);
    }

    public static void reset() {
        synchronized (RELOAD_LOCK) {
            cachedColors = Collections.emptyMap();
            disableGradient = false;
            lastCheckMs = 0L;
            lastPath = null;
            lastModified = Long.MIN_VALUE;
            lastLength = -1L;
        }
    }

    private static void reloadIfNeeded(String themeFilePath) {
        long now = System.currentTimeMillis();
        if (themeFilePath.equals(lastPath) && (now - lastCheckMs) <= CHECK_INTERVAL_MS) {
            return;
        }

        synchronized (RELOAD_LOCK) {
            now = System.currentTimeMillis();
            if (themeFilePath.equals(lastPath) && (now - lastCheckMs) <= CHECK_INTERVAL_MS) {
                return;
            }

            File file = new File(themeFilePath);
            if (!file.exists() || !file.isFile()) {
                cachedColors = Collections.emptyMap();
                disableGradient = false;
                lastModified = -1L;
                lastLength = -1L;
                lastPath = themeFilePath;
                lastCheckMs = now;
                return;
            }

            long mod = file.lastModified();
            long len = file.length();
            if (themeFilePath.equals(lastPath) && mod == lastModified && len == lastLength) {
                lastCheckMs = now;
                return;
            }

            HashMap<String, Integer> newMap = new HashMap<String, Integer>();
            boolean newDisableGradient = false;

            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    String trimmed = line.trim();
                    if (trimmed.isEmpty() || trimmed.startsWith("//")) {
                        continue;
                    }
                    if (trimmed.startsWith("Gradient: false")) {
                        newDisableGradient = true;
                        continue;
                    }
                    if (trimmed.startsWith("Gradient: true")) {
                        newDisableGradient = false;
                        continue;
                    }

                    int idx = trimmed.indexOf(": ");
                    if (idx <= 0) {
                        continue;
                    }

                    String key = trimmed.substring(0, idx);
                    String val = trimmed.substring(idx + 2);
                    int cIdx = val.indexOf("//");
                    if (cIdx >= 0) {
                        val = val.substring(0, cIdx);
                    }
                    String hex = val.trim();
                    if (!hex.startsWith("#")) {
                        continue;
                    }

                    Integer parsed = parseHexColor(hex.substring(1));
                    if (parsed != null) {
                        newMap.put(key, parsed);
                    }
                }

                cachedColors = Collections.unmodifiableMap(newMap);
                disableGradient = newDisableGradient;
                lastModified = mod;
                lastLength = len;
                lastPath = themeFilePath;
                lastCheckMs = now;
            } catch (IOException e) {
                // Keep the last known good theme snapshot if a transient read error occurs
                lastCheckMs = now;
            }
        }
    }

    private static Integer parseHexColor(String hex) {
        int len = hex.length();
        try {
            int r;
            int g;
            int b;
            int a;
            if (len == 3) {
                r = parseNibblePair(hex.charAt(0));
                g = parseNibblePair(hex.charAt(1));
                b = parseNibblePair(hex.charAt(2));
                a = 255;
            } else if (len == 4) {
                r = parseNibblePair(hex.charAt(0));
                g = parseNibblePair(hex.charAt(1));
                b = parseNibblePair(hex.charAt(2));
                a = parseNibblePair(hex.charAt(3));
            } else if (len == 6) {
                r = Integer.parseInt(hex.substring(0, 2), 16);
                g = Integer.parseInt(hex.substring(2, 4), 16);
                b = Integer.parseInt(hex.substring(4, 6), 16);
                a = 255;
            } else if (len == 8) {
                r = Integer.parseInt(hex.substring(0, 2), 16);
                g = Integer.parseInt(hex.substring(2, 4), 16);
                b = Integer.parseInt(hex.substring(4, 6), 16);
                a = Integer.parseInt(hex.substring(6, 8), 16);
            } else {
                return null;
            }
            if (r < 0 || g < 0 || b < 0 || a < 0) {
                return null;
            }
            return Integer.valueOf(((a & 0xFF) << 24) | ((r & 0xFF) << 16) | ((g & 0xFF) << 8) | (b & 0xFF));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static int parseNibblePair(char c) {
        int digit = Character.digit(c, 16);
        if (digit < 0) {
            return -1;
        }
        return (digit << 4) | digit;
    }
}
