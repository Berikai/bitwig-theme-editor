package dev.berikai.BitwigTheme;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Formats {@code theme.bte} files into clean, self-documenting sections while
 * keeping Bitwig Studio's runtime {@code ColorPatchClass} parser compatibility.
 */
public final class ThemeFormatter {
    private ThemeFormatter() {}

    /**
     * Immutable theme entry representing a single color key, value, and optional inline comment.
     */
    public static final class Entry {
        private final String key;
        private final String value;
        private final String comment;

        public Entry(String key, String value, String comment) {
            this.key = key;
            this.value = value;
            this.comment = comment != null ? comment.trim() : "";
        }

        public String getKey() {
            return key;
        }

        public String getValue() {
            return value;
        }

        public String getComment() {
            return comment;
        }
    }

    private static final class Section {
        final String title;
        final String[] keys;

        Section(String title, String... keys) {
            this.title = title;
            this.keys = keys;
        }
    }

    private static final List<Section> EXTENDED_SECTIONS = Collections.unmodifiableList(Arrays.asList(
            new Section(
                    "Note FX & Container Chains",
                    "Note FX Chain 1",
                    "Note FX Chain 2",
                    "Note FX Chain 3",
                    "Note FX Chain 4",
                    "Note FX Chain 5",
                    "Note FX Chain 6",
                    "Note FX Chain 7",
                    "Note FX Chain 8"
            ),
            new Section(
                    "Piano Roll",
                    "Piano Roll Black Key",
                    "Piano Roll White Key"
            ),
            new Section(
                    "EQ Frequency Bands & Curve",
                    "EQ Band 1",
                    "EQ Band 2",
                    "EQ Band 3",
                    "EQ Band 4",
                    "EQ Band 5",
                    "EQ Band 6",
                    "EQ Band 7",
                    "EQ Band 8",
                    "EQ Curve Line"
            ),
            new Section(
                    "Sampler Piano Keyboard",
                    "Sampler White Key (Active)",
                    "Sampler White Key (Inactive)",
                    "Sampler White Key (Pressed)",
                    "Sampler Black Key (Active)",
                    "Sampler Black Key (Inactive)",
                    "Sampler Black Key (Pressed)",
                    "Sampler Octave Text"
            ),
            new Section(
                    "Dynamics Visualizer",
                    "Dynamics Background",
                    "Dynamics Grid Line",
                    "Dynamics Center Line",
                    "Dynamics Input Line",
                    "Dynamics Meter Line"
            ),
            new Section(
                    "Tuner (Bitwig 6.1+)",
                    "Tuner Background",
                    "Tuner Tick (Dim)",
                    "Tuner Tick (Bright)",
                    "Tuner In Tune",
                    "Tuner Close",
                    "Tuner Far"
            ),
            new Section(
                    "Deactivated Track & Device Tint",
                    "Deactivated Overlay"
            ),
            new Section(
                    "Timeline (Decoupled in Bitwig 6+)",
                    "Top Level Timeline Background",
                    "Dark Timeline Background",
                    "Light Timeline Background",
                    "Irrelevant Timeline Background",
                    "Timeline Background Pattern",
                    "Timeline Primary Grid",
                    "Timeline Secondary Grid"
            )
    ));

    private static final Set<String> EXTENDED_KEYS;
    static {
        Set<String> keys = new HashSet<String>();
        for (Section section : EXTENDED_SECTIONS) {
            Collections.addAll(keys, section.keys);
        }
        EXTENDED_KEYS = Collections.unmodifiableSet(keys);
    }

    private static final Comparator<Entry> NATURAL_ENTRY_COMPARATOR = new Comparator<Entry>() {
        @Override
        public int compare(Entry a, Entry b) {
            return compareNatural(a.getKey(), b.getKey());
        }
    };

    /**
     * Compares two strings case-insensitively using natural numeric ordering for
     * contiguous digit sequences (so e.g. {@code Grey 2} comes before {@code Grey 10}).
     */
    public static int compareNatural(String a, String b) {
        int i = 0;
        int j = 0;
        int lenA = a.length();
        int lenB = b.length();

        while (i < lenA && j < lenB) {
            char ca = a.charAt(i);
            char cb = b.charAt(j);

            if (isAsciiDigit(ca) && isAsciiDigit(cb)) {
                int startA = i;
                while (i < lenA && isAsciiDigit(a.charAt(i))) {
                    i++;
                }
                int startB = j;
                while (j < lenB && isAsciiDigit(b.charAt(j))) {
                    j++;
                }

                int nzA = startA;
                while (nzA < i && a.charAt(nzA) == '0') {
                    nzA++;
                }
                int nzB = startB;
                while (nzB < j && b.charAt(nzB) == '0') {
                    nzB++;
                }

                int sigLenA = i - nzA;
                int sigLenB = j - nzB;
                if (sigLenA != sigLenB) {
                    return sigLenA < sigLenB ? -1 : 1;
                }

                for (int k = 0; k < sigLenA; k++) {
                    char da = a.charAt(nzA + k);
                    char db = b.charAt(nzB + k);
                    if (da != db) {
                        return da < db ? -1 : 1;
                    }
                }

                int totalLenA = i - startA;
                int totalLenB = j - startB;
                if (totalLenA != totalLenB) {
                    return totalLenA < totalLenB ? -1 : 1;
                }
            } else {
                char la = Character.toLowerCase(ca);
                char lb = Character.toLowerCase(cb);
                if (la != lb) {
                    return la < lb ? -1 : 1;
                }
                i++;
                j++;
            }
        }

        if (i != lenA || j != lenB) {
            return lenA < lenB ? -1 : 1;
        }
        return a.compareTo(b);
    }

    private static boolean isAsciiDigit(char c) {
        return c >= '0' && c <= '9';
    }

    /**
     * Returns cross-version compatibility alias keys for {@code key}, or {@code null} if none apply.
     */
    public static String[] getCrossVersionAliases(String key) {
        if (key == null) {
            return null;
        }
        switch (key) {
            case "Grid Line (Primary)":
                return new String[]{"Timeline Header Primary Grid", "Timeline Primary Grid"};
            case "Timeline Header Primary Grid":
            case "Timeline Primary Grid":
                return new String[]{"Grid Line (Primary)"};
            case "Grid Line (Secondary)":
                return new String[]{"Timeline Header Secondary Grid", "Timeline Secondary Grid"};
            case "Timeline Header Secondary Grid":
            case "Timeline Secondary Grid":
                return new String[]{"Grid Line (Secondary)"};
            case "Accent (hitech)":
                return new String[]{"Hitech on"};
            case "Hitech on":
                return new String[]{"Accent (hitech)"};
            case "Accent (default)":
                return new String[]{"On"};
            case "On":
                return new String[]{"Accent (default)"};
            case "Grey 0":
                return new String[]{"Hole (dark)"};
            case "Hole (dark)":
                return new String[]{"Grey 0"};
            case "Grey 1":
                return new String[]{"Dark Timeline Background"};
            case "Dark Timeline Background":
                return new String[]{"Grey 1"};
            case "Grey 2":
                return new String[]{"Light Timeline Background"};
            case "Light Timeline Background":
                return new String[]{"Grey 2"};
            case "Grey 3":
                return new String[]{"Hole (medium)"};
            case "Hole (medium)":
                return new String[]{"Grey 3"};
            case "Grey 5":
                return new String[]{"Panel body"};
            case "Panel body":
                return new String[]{"Grey 5"};
            case "Grey 6":
                return new String[]{"Selected Panel body"};
            case "Selected Panel body":
                return new String[]{"Grey 6"};
            case "Panel Stroke (focused)":
                return new String[]{"Active Panel stroke"};
            case "Active Panel stroke":
                return new String[]{"Panel Stroke (focused)"};
            case "White Selection":
                return new String[]{"Selection"};
            case "Selection":
                return new String[]{"White Selection"};
            case "White Selection (standby)":
                return new String[]{"Standby selection"};
            case "Standby selection":
                return new String[]{"White Selection (standby)"};
            default:
                return null;
        }
    }

    /**
     * Formats a theme as a string using {@link #writeTheme(PrintWriter, String, String, boolean, List)}.
     */
    public static String formatTheme(String bteVersion, String bitwigVersion, boolean gradientEnabled, List<Entry> entries) {
        StringWriter sw = new StringWriter();
        PrintWriter pw = new PrintWriter(sw);
        writeTheme(pw, bteVersion, bitwigVersion, gradientEnabled, entries);
        pw.flush();
        return sw.toString();
    }

    /**
     * Writes an organized {@code theme.bte} file to {@code writer}.
     */
    public static void writeTheme(
            PrintWriter writer,
            String bteVersion,
            String bitwigVersion,
            boolean gradientEnabled,
            List<Entry> entries) {
        writer.println("// Theme file generated by Bitwig Theme Editor " + (bteVersion != null ? bteVersion : ""));
        writer.println("// Bitwig Studio version: " + (bitwigVersion != null ? bitwigVersion : ""));
        writer.println("Gradient: " + gradientEnabled);

        Map<String, Entry> deduplicated = new LinkedHashMap<String, Entry>();
        if (entries != null) {
            for (Entry entry : entries) {
                if (entry == null || entry.getKey() == null) {
                    continue;
                }
                if (!deduplicated.containsKey(entry.getKey())) {
                    deduplicated.put(entry.getKey(), entry);
                }
            }
        }

        Map<String, Entry> extendedByKey = new HashMap<String, Entry>();
        List<Entry> nativeEntries = new ArrayList<Entry>();
        for (Entry entry : deduplicated.values()) {
            if (EXTENDED_KEYS.contains(entry.getKey())) {
                extendedByKey.put(entry.getKey(), entry);
            } else {
                nativeEntries.add(entry);
            }
        }
        Collections.sort(nativeEntries, NATURAL_ENTRY_COMPARATOR);

        Set<String> writtenKeys = new HashSet<String>(deduplicated.keySet());
        List<Entry> aliasEntries = new ArrayList<Entry>();
        for (Entry primary : deduplicated.values()) {
            String[] aliases = getCrossVersionAliases(primary.getKey());
            if (aliases == null) {
                continue;
            }
            for (String alias : aliases) {
                if (writtenKeys.add(alias)) {
                    aliasEntries.add(new Entry(alias, primary.getValue(), ""));
                }
            }
        }
        Collections.sort(aliasEntries, NATURAL_ENTRY_COMPARATOR);

        // Emit BTE Extended Colors (only if at least one extended entry exists)
        List<SectionEntries> nonEmptyExtended = new ArrayList<SectionEntries>();
        for (Section section : EXTENDED_SECTIONS) {
            List<Entry> sectionEntries = new ArrayList<Entry>();
            for (String key : section.keys) {
                Entry e = extendedByKey.get(key);
                if (e != null) {
                    sectionEntries.add(e);
                }
            }
            if (!sectionEntries.isEmpty()) {
                nonEmptyExtended.add(new SectionEntries(section.title, sectionEntries));
            }
        }

        if (!nonEmptyExtended.isEmpty()) {
            writer.println();
            writer.println("// --- BTE Extended Colors ---");
            for (int i = 0; i < nonEmptyExtended.size(); i++) {
                if (i > 0) {
                    writer.println();
                }
                SectionEntries sec = nonEmptyExtended.get(i);
                writer.println("// " + sec.title);
                for (Entry e : sec.entries) {
                    writeEntry(writer, e);
                }
            }
        }

        if (!nativeEntries.isEmpty()) {
            writer.println();
            writer.println("// --- Bitwig Studio Colors ---");
            for (Entry e : nativeEntries) {
                writeEntry(writer, e);
            }
        }

        if (!aliasEntries.isEmpty()) {
            writer.println();
            writer.println("// --- Cross-Version Compatibility Aliases ---");
            for (Entry e : aliasEntries) {
                writeEntry(writer, e);
            }
        }
    }

    private static void writeEntry(PrintWriter writer, Entry e) {
        String comment = !e.getComment().isEmpty() ? " // " + e.getComment() : "";
        writer.println(e.getKey() + ": " + e.getValue() + comment);
    }

    private static final class SectionEntries {
        final String title;
        final List<Entry> entries;

        SectionEntries(String title, List<Entry> entries) {
            this.title = title;
            this.entries = entries;
        }
    }
}
