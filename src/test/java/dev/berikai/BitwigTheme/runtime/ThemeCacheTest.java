package dev.berikai.BitwigTheme.runtime;

import com.sun.management.UnixOperatingSystemMXBean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.management.ManagementFactory;
import java.lang.management.OperatingSystemMXBean;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;

import static org.junit.jupiter.api.Assertions.*;

class ThemeCacheTest {

    @TempDir
    Path temp;

    @BeforeEach
    void setUp() {
        ThemeCache.reset();
    }

    @AfterEach
    void tearDown() {
        ThemeCache.reset();
    }

    @Test
    void parsesHexVariantsCommentsGradientAndExactKeys() throws Exception {
        Path theme = temp.resolve("theme.bte");
        String content = ""
                + "// Header comment\n"
                + "\n"
                + "Gradient: false\n"
                + "Short3: #f80\n"
                + "Short4: #f804 // inline comment\n"
                + "Full6: #1a2b3c\n"
                + "Full8: #11223344\n"
                + "BadLen: #12345\n"
                + "BadChars: #zzzzzz\n"
                + "Clip Automation Color: #abcdef\n"
                + "Clip: #010203\n";
        Files.write(theme, content.getBytes(StandardCharsets.UTF_8));

        String path = theme.toString();
        assertEquals(Integer.valueOf(0xFFFF8800), ThemeCache.getColor(path, "Short3"));
        assertTrue(ThemeCache.isGradientDisabled());
        assertEquals(Integer.valueOf(0x44FF8800), ThemeCache.getColor(path, "Short4"));
        assertEquals(Integer.valueOf(0xFF1A2B3C), ThemeCache.getColor(path, "Full6"));
        assertEquals(Integer.valueOf(0x44112233), ThemeCache.getColor(path, "Full8"));
        assertNull(ThemeCache.getColor(path, "BadLen"));
        assertNull(ThemeCache.getColor(path, "BadChars"));
        assertEquals(Integer.valueOf(0xFF010203), ThemeCache.getColor(path, "Clip"));
        assertEquals(Integer.valueOf(0xFFABCDEF), ThemeCache.getColor(path, "Clip Automation Color"));
        assertNull(ThemeCache.getColor(path, "Missing Key"));
    }

    @Test
    void reloadsWhenFileChangesAndHandlesMissingFile() throws Exception {
        Path theme = temp.resolve("theme.bte");
        String path = theme.toString();

        assertNull(ThemeCache.getColor(path, "Panel body"));
        assertFalse(ThemeCache.isGradientDisabled());

        Thread.sleep(1100);
        Files.write(theme, "Gradient: false\nPanel body: #102030\n".getBytes(StandardCharsets.UTF_8));
        assertEquals(Integer.valueOf(0xFF102030), ThemeCache.getColor(path, "Panel body"));
        assertTrue(ThemeCache.isGradientDisabled());

        Thread.sleep(1100);
        Files.write(theme, "Gradient: true\nPanel body: #405060\n".getBytes(StandardCharsets.UTF_8));
        Files.setLastModifiedTime(theme, FileTime.fromMillis(System.currentTimeMillis() + 5000));
        assertEquals(Integer.valueOf(0xFF405060), ThemeCache.getColor(path, "Panel body"));
        assertFalse(ThemeCache.isGradientDisabled());

        Thread.sleep(1100);
        Files.delete(theme);
        assertNull(ThemeCache.getColor(path, "Panel body"));
    }

    @Test
    void doesNotLeakFileDescriptorsAcrossRepeatedLookups() throws Exception {
        Path theme = temp.resolve("theme.bte");
        Files.write(theme, "Panel body: #123456\nAccent (hitech): #ff00aa\n".getBytes(StandardCharsets.UTF_8));
        String path = theme.toString();

        // Warm up
        assertEquals(Integer.valueOf(0xFF123456), ThemeCache.getColor(path, "Panel body"));

        OperatingSystemMXBean osBean = ManagementFactory.getOperatingSystemMXBean();
        if (!(osBean instanceof UnixOperatingSystemMXBean)) {
            return;
        }
        UnixOperatingSystemMXBean unix = (UnixOperatingSystemMXBean) osBean;
        long before = unix.getOpenFileDescriptorCount();

        for (int i = 0; i < 10_000; i++) {
            assertEquals(Integer.valueOf(0xFF123456), ThemeCache.getColor(path, "Panel body"));
            assertEquals(Integer.valueOf(0xFFFF00AA), ThemeCache.getColor(path, "Accent (hitech)"));
        }

        long after = unix.getOpenFileDescriptorCount();
        assertTrue(after - before <= 2, "Expected zero FD leak, delta was " + (after - before));
    }

    @Test
    void patchesTunerDisplayAndHistorySkslShadersFromTheme() throws Exception {
        Path theme = temp.resolve("theme.bte");
        String themeContent = ""
                + "Tuner Background: #ff0000\n"
                + "Tuner Tick (Dim): #112233\n"
                + "Tuner Tick (Bright): #445566\n"
                + "Tuner In Tune: #00ff00\n"
                + "Tuner Close: #ffff00\n"
                + "Tuner Far: #0000ff\n";
        Files.write(theme, themeContent.getBytes(StandardCharsets.UTF_8));
        String path = theme.toString();

        String displaySrc = ""
                + "const half3 COL_BG_DARK       = half3(0.11, 0.11, 0.11);\n"
                + "const half3 COL_TICK_DIM      = half3(0.25, 0.26, 0.28);\n"
                + "const half3 COL_TICK_BRIGHT   = half3(0.55, 0.56, 0.58);\n"
                + "const half3 COL_IN_TUNE       = half3(0.15, 0.85, 0.45);\n"
                + "const half3 COL_CLOSE         = half3(0.95, 0.75, 0.20);\n"
                + "const half3 COL_FAR           = half3(0.95, 0.30, 0.25);\n";
        String patchedDisplay = ThemeCache.patchSkslShader(path, "TunerDisplayShader.sksl", displaySrc);
        assertTrue(patchedDisplay.contains("const half3 COL_BG_DARK       = half3(1.0000, 0.0000, 0.0000);"));
        assertTrue(patchedDisplay.contains("const half3 COL_TICK_DIM      = half3(0.0667, 0.1333, 0.2000);"));
        assertTrue(patchedDisplay.contains("const half3 COL_TICK_BRIGHT   = half3(0.2667, 0.3333, 0.4000);"));
        assertTrue(patchedDisplay.contains("const half3 COL_IN_TUNE       = half3(0.0000, 1.0000, 0.0000);"));
        assertTrue(patchedDisplay.contains("const half3 COL_CLOSE         = half3(1.0000, 1.0000, 0.0000);"));
        assertTrue(patchedDisplay.contains("const half3 COL_FAR           = half3(0.0000, 0.0000, 1.0000);"));

        String historySrc = ""
                + "const half3 COL_IN_TUNE       = half3(0.15, 0.85, 0.45);\n"
                + "const half3 COL_CLOSE         = half3(0.95, 0.75, 0.20);\n"
                + "const half3 COL_FAR           = half3(0.95, 0.30, 0.25);\n"
                + "if (confidence > 0.0)\n"
                + "   return half4(getTuneColor(absError), confidence) * confidence;\n"
                + "else\n"
                + "   return half4(0.,0.,0.,0.);\n";
        String patchedHistory = ThemeCache.patchSkslShader(path, "TunerHistoryShader.sksl", historySrc);
        assertTrue(patchedHistory.contains("const half3 COL_IN_TUNE       = half3(0.0000, 1.0000, 0.0000);"));
        assertTrue(patchedHistory.contains("const half3 COL_CLOSE         = half3(1.0000, 1.0000, 0.0000);"));
        assertTrue(patchedHistory.contains("const half3 COL_FAR           = half3(0.0000, 0.0000, 1.0000);"));
        assertTrue(patchedHistory.contains("return half4(getTuneColor(absError), confidence) * confidence;"));
        assertTrue(patchedHistory.contains("return half4(0.,0.,0.,0.);"));

        // Unrelated shaders and missing keys pass through safely
        assertEquals(displaySrc, ThemeCache.patchSkslShader(path, "SomeOtherShader.sksl", displaySrc));
        assertEquals("unknown text", ThemeCache.patchSkslShader(path, "TunerDisplayShader.sksl", "unknown text"));

        Files.write(theme, "".getBytes(StandardCharsets.UTF_8));
        Files.setLastModifiedTime(theme, FileTime.fromMillis(System.currentTimeMillis() + 5000));
        ThemeCache.reset();
        assertEquals(displaySrc, ThemeCache.patchSkslShader(path, "TunerDisplayShader.sksl", displaySrc));
        assertEquals(historySrc, ThemeCache.patchSkslShader(path, "TunerHistoryShader.sksl", historySrc));
    }
}
