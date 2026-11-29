package dev.berikai.BitwigTheme;

import com.formdev.flatlaf.intellijthemes.materialthemeuilite.FlatMTMaterialDarkerIJTheme;
import com.formdev.flatlaf.util.SystemInfo;
import dev.berikai.BitwigTheme.UI.MainUI;
import dev.berikai.BitwigTheme.asm.JarNode;
import dev.berikai.BitwigTheme.core.BitwigClass;
import dev.berikai.BitwigTheme.core.PatchClass;
import dev.berikai.BitwigTheme.core.IntegrityClass;
import dev.berikai.BitwigTheme.core.impl.BridgePatchClass;
import dev.berikai.BitwigTheme.core.impl.ColorPatchClass;
import dev.berikai.BitwigTheme.core.impl.NoteFXPatchClass;
import dev.berikai.BitwigTheme.core.impl.PianoRollPatchClass;
import dev.berikai.BitwigTheme.core.impl.EQPatchClass;
import dev.berikai.BitwigTheme.core.impl.SamplerPianoPatchClass;
import dev.berikai.BitwigTheme.core.impl.DynamicsPatchClass;
import dev.berikai.BitwigTheme.core.impl.TimelinePatchClass;
import dev.berikai.BitwigTheme.core.impl.TitlebarAccentPatchClass;
import dev.berikai.BitwigTheme.core.impl.SceneHeaderPatchClass;
import dev.berikai.BitwigTheme.core.impl.DeactivatedPatchClass;
import dev.berikai.BitwigTheme.core.impl.TunerPatchClass;
import org.objectweb.asm.tree.FieldNode;

import javax.swing.*;
import java.awt.*;
import java.io.File;
import java.io.IOException;
import java.net.URISyntaxException;
import java.util.zip.ZipException;

public class Main {
    public static String version; // Project version
    public static String bitwigVersion; // Bitwig Studio version, obtained from BitwigClass
    public static String configPath; // Path to config directory
    private static String configPathError; // Why the config directory could not be initialized, null if usable
    public static JarNode jar; // ASM-tree JarNode object for bitwig.jar
    public static boolean isGUI = false; // Whether the app is running with GUI or command line
    public static boolean isGlobalTheme = false; // Whether to use a global theme file instead of version-specific

    private static void printUsage() throws URISyntaxException {
        // Get bitwig-theme-editor-x.x.x.jar location
        String jarName = new File(Main.class.getProtectionDomain().getCodeSource().getLocation().toURI().getPath()).getName();

        // Print usage
        System.out.println("Usage:  java -jar " + jarName + " [--global-theme] [--config-dir <path>] [<bitwig-jar-path>]");
        System.out.println();
        System.out.println("Options:");
        System.out.println("  --global-theme       Use a single theme.bte for all Bitwig versions");
        System.out.println("  --config-dir <path>  Override the config directory (default: platform-specific)");
        System.out.println();
        System.out.println("If <bitwig-jar-path> is omitted, the graphical editor is launched.");
        System.out.println("The " + ConfigPaths.ENV_OVERRIDE + " environment variable can also override the config directory.");
    }

    public static void main(String[] args) throws Exception {
        // Get version
        version = Main.class.getPackage().getImplementationVersion();
        version = (version != null) ? version : "Development";

        // Print introduction
        System.out.println("Bitwig Theme Editor " + version);
        System.out.println("DISCLAIMER: This is an unofficial free open source 3rd party tool, made with educational purposes only. Author is not responsible for any damage caused by using this tool. Use at your own risk.");
        System.out.println();

        // Parse arguments. The GUI is launched when no bitwig.jar path is given.
        String bitwigPath = null;
        String configDirOverride = null;
        boolean wrongUsage = false;

        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            if (arg.equals("--global-theme")) {
                isGlobalTheme = true;
            } else if (arg.equals("--config-dir")) {
                if (i + 1 >= args.length) {
                    wrongUsage = true;
                    break;
                }
                configDirOverride = args[++i].trim();
            } else if (arg.startsWith("--config-dir=")) {
                configDirOverride = arg.substring("--config-dir=".length()).trim();
            } else if (arg.startsWith("--")) {
                System.out.println("ERROR: Unknown option: " + arg);
                wrongUsage = true;
                break;
            } else if (bitwigPath == null) {
                bitwigPath = arg;
            } else {
                wrongUsage = true; // Too many arguments
                break;
            }
        }

        // Print usage, if arguments are invalid
        if (wrongUsage) {
            System.out.println("ERROR: Wrong usage!");
            System.out.println();
            printUsage();
            return;
        }

        if (configDirOverride != null && configDirOverride.isEmpty()) {
            configDirOverride = null;
        }

        // Initialize the config directory.
        // Precedence: --config-dir > BTE_CONFIG_DIR > platform defaults (see ConfigPaths).
        String configDirOrigin = configDirOverride != null ? "--config-dir" : ConfigPaths.ENV_OVERRIDE;
        String configDirValue = configDirOverride != null ? configDirOverride : System.getenv(ConfigPaths.ENV_OVERRIDE);
        initializeConfigPath(configDirValue, configDirOrigin);

        // Run UI, if no bitwig.jar path was given
        if (bitwigPath == null) {
            // macOS specific settings
            if(SystemInfo.isMacOS) {
                System.setProperty("apple.awt.application.name", "Bitwig Theme Editor");
                System.setProperty("apple.awt.application.appearance", "system");
                //System.setProperty("apple.laf.useScreenMenuBar", "true"); // Not sure if this is better in terms of UX
            }

            UIManager.setLookAndFeel(new FlatMTMaterialDarkerIJTheme());

            if (configPathError != null) {
                if (!GraphicsEnvironment.isHeadless()) {
                    JOptionPane.showMessageDialog(null, configPathError, "Configuration Error", JOptionPane.ERROR_MESSAGE);
                }
                return;
            }

            try {
                isGUI = true;
                new MainUI();
            } catch (HeadlessException headlessException) {
                System.out.println("ERROR: GUI cannot be run in headless environment.");
                System.out.println(" -> Make sure your JRE/JDK installation includes GUI support (e.g. Oracle JDK).");
                System.out.println(" -> As a last resort, you can use command line with jar path instead.");
                System.out.println();
                printUsage();
                System.out.println();
            }
            return;
        }

        // The config directory path is embedded into the patched jar, so stop early
        // when it is unusable instead of producing a broken patch.
        if (configPathError != null) {
            System.exit(1);
        }

        // Create an ASM-tree JarNode object for bytecode manipulation
        try {
            jar = new JarNode(bitwigPath);
        } catch (ZipException e) {
            System.out.println("ERROR: JAR file " + bitwigPath + " is not valid or corrupted.");
            System.out.println();
            throw new RuntimeException(e);
        } catch (Exception e) {
            System.out.println("ERROR: JAR file " + bitwigPath + " does not exist or could not be accessed. Try to run as admin/root.");
            System.out.println();
            throw new RuntimeException(e);
        }

        // Patch jar
        // 1 = success, 0 = fail
        final int result = applyPatch(bitwigPath, jar);
        if(result == 1) {
            // Brief usage instruction
            System.out.println("Patch successful!");
            System.out.println();
            System.out.println("1. Run Bitwig Studio (run as admin/root if step 2 fails)");
            System.out.println("2. A file named 'default.bte' will be created in the directory: ");
            System.out.println(" -> " + getVersionConfigPath("default.bte"));
            System.out.println("3. Create a file named 'theme.bte' in the same directory");
            System.out.println("4. Add the lines of the color values you want to change, modify, and save");
            System.out.println("5. Click on the 'Dashboard Button' or resize the window to render changes");
            System.out.println("Note: You can also run this app with GUI to change theme!");
            System.out.println();

            System.out.println("Happy theming!");
            System.out.println();
        }

        // ❤
        System.out.println("If you enjoy the project and feel like showing a little love, thank you!");
        System.out.println("❤ Donate ETH/BNB: 0x3aCdA83c0EAD65033cD532357De3c8B71b1C94d5");
        System.out.println("❤ Buy Me A Coffee: https://buymeacoffee.com/verdant");
        System.out.println();
    }

    public static int applyPatch(String bitwig_path, JarNode jar) {
        System.out.println("Patching started...");

        // Reset static patcher and mapping state to avoid cross-version contamination
        PatchClass.mappings.clear();
        JarNode.getModifiedNodes().clear();
        JarNode.getComputeMaxNodes().clear();
        JarNode.getInjectedClasses().clear();

        BitwigClass bwClass = new BitwigClass(jar.getNodes());
        if (!bwClass.isBitwigJAR()) {
            System.out.println("ERROR: Selected JAR file is not Bitwig Studio JAR.");
            System.out.println();
            return 3;
        }

        bitwigVersion = bwClass.getVersion();
        System.out.println("Detected Bitwig Studio version: " + bitwigVersion);

        // Initialize Tier 1 (Core) class patchers
        PatchClass colorClass = new ColorPatchClass(jar.getNodes());
        PatchClass bridgeClass = new BridgePatchClass(jar.getNodes());

        // Tier 1 Validation: Core theming engine must be present and valid
        if (colorClass.getClassNode() == null || bridgeClass.getClassNode() == null) {
            String msg = "Core theming engine could not be identified for Bitwig Studio version: " + bitwigVersion + "\nPatching aborted to protect your installation.";
            System.out.println("ERROR: " + msg);
            if (isGUI) {
                JOptionPane.showMessageDialog(null, msg, "Version Incompatible", JOptionPane.ERROR_MESSAGE);
            }
            return 2;
        }

        // Initialize Tier 2 (Widget Enhancements) class patchers
        PatchClass noteFXClass = new NoteFXPatchClass(jar.getNodes());
        PatchClass pianoRollClass = new PianoRollPatchClass(jar.getNodes());
        PatchClass eqClass = new EQPatchClass(jar.getNodes());
        PatchClass samplerPianoClass = new SamplerPianoPatchClass(jar.getNodes());
        PatchClass dynamicsClass = new DynamicsPatchClass(jar.getNodes());
        PatchClass timelineClass = new TimelinePatchClass(jar.getNodes());
        PatchClass titlebarAccentClass = new TitlebarAccentPatchClass(jar.getNodes());
        PatchClass sceneHeaderClass = new SceneHeaderPatchClass(jar.getNodes());
        PatchClass deactivatedClass = new DeactivatedPatchClass(jar.getNodes());
        PatchClass tunerClass = new TunerPatchClass(jar.getNodes());

        // Check if ColorClass already has the field "colorName"
        // This is to prevent double patching
        boolean alreadyPatched = false;
        boolean hasIsCustomized = false;
        for (FieldNode field : colorClass.getClassNode().fields) {
            if (field.name.equals("colorName") && field.desc.equals("Ljava/lang/String;")) {
                alreadyPatched = true;
            }
            if (field.name.equals("isCustomized") && field.desc.equals("Z")) {
                hasIsCustomized = true;
            }
        }

        if (alreadyPatched) {
            System.out.println(" -> Your bitwig.jar is already patched :)");

            if (!hasIsCustomized) {
                System.out.println(" -> Note: An older patch was detected. To enable Note FX chain coloring, Piano Roll, and Knob overrides, please restore original jar from " + bitwig_path + ".bak (or reinstall) and re-patch.");
            }

            // If already patched, try to migrate from previous versions (bte paths and legacy FD leak)
            boolean hasThemeCache = jar.getFiles().containsKey(ColorPatchClass.THEME_CACHE_INTERNAL + ".class");
            boolean migratedBridge = ((BridgePatchClass) bridgeClass).migrateFromPreviousVersions();
            boolean migratedColor = !hasThemeCache && ((ColorPatchClass) colorClass).migrateFromPreviousVersions();
            if (migratedBridge || migratedColor) {
                try {
                    boolean createBackup = !new File(bitwig_path + ".bak").exists();
                    jar.export(bitwig_path, createBackup);
                } catch (IOException e) {
                    System.out.println("ERROR: Failed to migrate jar. Couldn't write to JAR file.");
                    System.out.println();
                    e.printStackTrace();
                    if(isGUI) {
                        JOptionPane.showMessageDialog(null,
                                "Failed to patch jar.\nError: " + e.getMessage(),
                                "Error!",
                                JOptionPane.INFORMATION_MESSAGE);
                    }
                    return 2;
                }
            }

            System.out.println();
            return 0;
        }

        System.out.println("WARNING: This is first time patching your bitwig.jar.");
        System.out.println(" -> A backup of original jar will be created at: " + bitwig_path + ".bak");
        System.out.println(" -> If anything goes wrong, restore the backup and try again.");
        System.out.println();

        // Write all PatchClasss.mappings elements to console
        // It can be helpful for the folks who want to experiment with the bytecode themselves
        for (String key : PatchClass.mappings.keySet()) {
            System.out.println("> Mapping: " + key + " -> " + PatchClass.mappings.get(key));
        }
        System.out.println();

        // Apply Tier 1 (Core) patches
        colorClass.patch();
        bridgeClass.patch();

        // Apply Tier 2 (Widget Enhancements) patches safely
        if (noteFXClass.getClassNode() != null && noteFXClass.getMethodNode() != null) {
            noteFXClass.patch();
        } else {
            System.out.println("WARNING: Skipping Note FX chain patch (widget not identified in this version).");
        }

        if (pianoRollClass.getClassNode() != null && pianoRollClass.getMethodNode() != null) {
            pianoRollClass.patch();
        } else {
            System.out.println("WARNING: Skipping Piano Roll patch (widget not identified in this version).");
        }

        if (eqClass.getClassNode() != null && eqClass.getMethodNode() != null) {
            eqClass.patch();
        } else {
            System.out.println("WARNING: Skipping EQ bands patch (widget not identified in this version).");
        }

        if (samplerPianoClass.getClassNode() != null && samplerPianoClass.getMethodNode() != null) {
            samplerPianoClass.patch();
        } else {
            System.out.println("WARNING: Skipping Sampler piano patch (widget not identified in this version).");
        }

        if (dynamicsClass.getClassNode() != null) {
            dynamicsClass.patch();
        } else {
            System.out.println("WARNING: Skipping Dynamics history display patch (widget not identified in this version).");
        }

        if (timelineClass.getClassNode() != null) {
            timelineClass.patch();
        }

        if (titlebarAccentClass.getClassNode() != null) {
            titlebarAccentClass.patch();
        }

        if (sceneHeaderClass.getClassNode() != null) {
            sceneHeaderClass.patch();
        }

        if (deactivatedClass.getClassNode() != null) {
            deactivatedClass.patch();
        } else {
            System.out.println("WARNING: Skipping Deactivated overlay patch (widget method not identified in this version).");
        }

        if (tunerClass.getClassNode() != null && tunerClass.getMethodNode() != null) {
            tunerClass.patch();
        }

        // Disable integrity check
        IntegrityClass integrityClass = new IntegrityClass(jar.getNodes());
        integrityClass.disableIntegrity();

        // Try exporting and overwriting the jar
        // If the operation succeeds, return 1
        try {
            File bitwigFile = new File(bitwig_path);
            if (bitwigFile.canWrite()) {
                jar.export(bitwig_path, true);
                return 1;
            } else {
                String os = System.getProperty("os.name").toLowerCase();
                System.out.println("WARNING: You don't have write permission for " + bitwig_path);

                if (os.contains("linux")) {
                    return escalateLinux(bitwig_path, jar);
                } else if (os.contains("mac")) {
                    return escalateMac(bitwig_path, jar);
                } else if (os.contains("win")) {
                    String msg = "You don't have write permission for this file.\nPlease restart this application as Administrator and try again.";
                    System.out.println("ERROR: " + msg);
                    if (isGUI) {
                        JOptionPane.showMessageDialog(null, msg, "Permission Denied", JOptionPane.ERROR_MESSAGE);
                    }
                    return 2;
                } else {
                     String msg = "You don't have write permission for this file.\nPlease run this application as root/administrator.";
                    System.out.println("ERROR: " + msg);
                    if (isGUI) {
                        JOptionPane.showMessageDialog(null, msg, "Permission Denied", JOptionPane.ERROR_MESSAGE);
                    }
                    return 2;
                }
            }
        } catch (Exception e) {
            System.out.println("ERROR: Failed to patch jar. Couldn't write to JAR file.");
            System.out.println();
            e.printStackTrace();
            if(isGUI) {
                JOptionPane.showMessageDialog(null,
                        "Failed to patch jar.\nError: " + e.getMessage(),
                        "Error!",
                        JOptionPane.INFORMATION_MESSAGE);
            }
            return 2;
        }
    }

    private static int escalateLinux(String bitwig_path, JarNode jar) throws IOException, InterruptedException {
        if (isGUI) {
            int response = JOptionPane.showConfirmDialog(null,
                    "You don't have write permission for this file.\n" +
                            "Do you want to attempt to patch it with root privileges using pkexec?",
                    "Permission Denied",
                    JOptionPane.YES_NO_OPTION);
            if (response != JOptionPane.YES_OPTION) {
                return 2;
            }
        }

        System.out.println(" -> Attempting to use pkexec (Linux) to escalate privileges...");
        
        // Create temp file
        File tempFile = File.createTempFile("bitwig-patched", ".jar");
        jar.export(tempFile.getAbsolutePath(), false);
        
        // Construct command
        String[] command = {
            "pkexec",
            "sh",
            "-c",
            "cp \"" + bitwig_path + "\" \"" + bitwig_path + ".bak\" && cp \"" + tempFile.getAbsolutePath() + "\" \"" + bitwig_path + "\""
        };
        
        ProcessBuilder pb = new ProcessBuilder(command);
        pb.inheritIO();
        Process process = pb.start();
        int exitCode = process.waitFor();
        
        if (exitCode == 0) {
            tempFile.delete();
            return 1;
        } else {
            System.out.println("ERROR: Privilege escalation failed or was cancelled.");
            if (isGUI) {
                JOptionPane.showMessageDialog(null,
                        "Privilege escalation failed or was cancelled.",
                        "Error",
                        JOptionPane.ERROR_MESSAGE);
            }
            tempFile.delete();
            return 2;
        }
    }

    private static int escalateMac(String bitwig_path, JarNode jar) throws IOException, InterruptedException {
        if (isGUI) {
            int response = JOptionPane.showConfirmDialog(null,
                    "You don't have write permission for this file.\n" +
                            "Do you want to attempt to patch it with administrator privileges?",
                    "Permission Denied",
                    JOptionPane.YES_NO_OPTION);
            if (response != JOptionPane.YES_OPTION) {
                return 2;
            }
        }

        System.out.println(" -> Attempting to use osascript (macOS) to escalate privileges...");

        // Create temp file
        File tempFile = File.createTempFile("bitwig-patched", ".jar");
        jar.export(tempFile.getAbsolutePath(), false);

        // Construct command
        // We use AppleScript to run shell script with administrator privileges
        // cp "src" "dst.bak" && cp "temp" "dst"
        String shellScript = "cp \\\"" + bitwig_path + "\\\" \\\"" + bitwig_path + ".bak\\\" && cp \\\"" + tempFile.getAbsolutePath() + "\\\" \\\"" + bitwig_path + "\\\"";
        String appleScript = "do shell script \"" + shellScript + "\" with administrator privileges";

        String[] command = {
                "osascript",
                "-e",
                appleScript
        };

        ProcessBuilder pb = new ProcessBuilder(command);
        pb.inheritIO();
        Process process = pb.start();
        int exitCode = process.waitFor();

        if (exitCode == 0) {
            tempFile.delete();
            return 1;
        } else {
            System.out.println("ERROR: Privilege escalation failed or was cancelled.");
            if (isGUI) {
                JOptionPane.showMessageDialog(null,
                        "Privilege escalation failed or was cancelled.",
                        "Error",
                        JOptionPane.ERROR_MESSAGE);
            }
            tempFile.delete();
            return 2;
        }
    }


    private static void initializeConfigPath(String overrideValue, String overrideOrigin) {
        ConfigPaths.Resolution resolution = ConfigPaths.resolve(
                System.getProperty("os.name"),
                System.getProperty("user.home"),
                System.getenv("APPDATA"),
                System.getenv(ConfigPaths.ENV_XDG_CONFIG_HOME),
                overrideValue,
                overrideOrigin);

        for (String warning : resolution.warnings()) {
            System.err.println("WARNING: " + warning);
        }

        File configDir = resolution.directory();
        boolean created = false;
        if (!configDir.isDirectory()) {
            created = configDir.mkdirs();
        }

        if (!configDir.isDirectory()) {
            System.err.println("ERROR: Could not create the config directory: " + configDir);
            System.err.println(" -> Check the path and its permissions, or set " + ConfigPaths.ENV_OVERRIDE
                    + " to a writable directory.");
            configPathError = "Could not create the config directory:\n" + configDir
                    + "\n\nCheck the path and its permissions, or set " + ConfigPaths.ENV_OVERRIDE
                    + " to a writable directory.";
        } else {
            System.out.println((created ? "Created config directory: " : "Config directory: ")
                    + configDir + " (" + resolution.origin() + ")");
            if (!configDir.canWrite()) {
                System.err.println("WARNING: The config directory is not writable: " + configDir);
            }
        }

        configPath = configDir.getAbsolutePath();
    }

    public static String getVersionConfigPath(String filename) {
        String versionDirName = "versions";
        String directoryPath = configPath + File.separator + versionDirName + File.separator + bitwigVersion;

        // Create directory if it doesn't exist
        File versionDir = new File(directoryPath);
        if (versionDir.mkdirs()) {
            System.out.println("Created version config directory: " + directoryPath);
        } else if (!versionDir.isDirectory()) {
            System.err.println("ERROR: Could not create version config directory: " + directoryPath);
        }

        return directoryPath + File.separator + filename;

    }

    public static String getThemeConfigPath() {
        if (isGlobalTheme) {
            return configPath + File.separator + "theme.bte";
        } else {
            return getVersionConfigPath("theme.bte");
        }
    }
}