package dev.berikai.BitwigTheme.core.impl;

import com.sun.management.UnixOperatingSystemMXBean;
import dev.berikai.BitwigTheme.asm.CustomClassWriter;
import dev.berikai.BitwigTheme.asm.JarNode;
import dev.berikai.BitwigTheme.core.PatchClass;
import dev.berikai.BitwigTheme.runtime.ThemeCache;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.util.CheckClassAdapter;

import java.lang.management.ManagementFactory;
import java.lang.management.OperatingSystemMXBean;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;

import static org.junit.jupiter.api.Assertions.*;

class ColorPatchClassTest {

    @TempDir
    Path temp;

    @BeforeEach
    void setUp() {
        PatchClass.mappings.clear();
        JarNode.getModifiedNodes().clear();
        JarNode.getComputeMaxNodes().clear();
        JarNode.getInjectedClasses().clear();
        ThemeCache.reset();
    }

    @AfterEach
    void tearDown() {
        ThemeCache.reset();
    }

    @Test
    void patchesPost52ColorClassAndExecutesWithoutLeakingFDs() throws Exception {
        ClassNode colorNode = buildSyntheticPost52ColorClass("test/FakeColorPost52");
        HashMap<String, ClassNode> nodes = new HashMap<>();
        nodes.put(colorNode.name, colorNode);

        ColorPatchClass patcher = new ColorPatchClass(nodes);
        patcher.patch();

        byte[] themeCacheBytes = JarNode.getInjectedClasses().get(ColorPatchClass.THEME_CACHE_INTERNAL);
        assertNotNull(themeCacheBytes, "ThemeCache.class must be queued for injection");

        byte[] patchedColorBytes = serializeAndVerify(colorNode, nodes);

        Path theme = temp.resolve("theme.bte");
        Files.write(theme, (
                "Gradient: false\n"
                        + "Panel body: #112233\n"
                        + "Clear Key: #44556600\n"
        ).getBytes(StandardCharsets.UTF_8));

        ByteArrayClassLoader loader = new ByteArrayClassLoader(getClass().getClassLoader());
        loader.define("test.FakeColorPost52", patchedColorBytes);

        Class<?> colorCls = loader.loadClass("test.FakeColorPost52");
        Field themeFilePath = colorCls.getField("themeFilePath");
        Field disableGradient = colorCls.getField("disableGradient");
        Field colorName = colorCls.getField("colorName");
        Field isCustomized = colorCls.getField("isCustomized");
        Method getColorInteger = colorCls.getMethod("getColorInteger");

        themeFilePath.set(null, theme.toString());

        Object c1 = colorCls.getConstructor().newInstance();
        colorName.set(c1, "Panel body");
        assertEquals(0xFF112233, ((Integer) getColorInteger.invoke(c1)).intValue());
        assertTrue(isCustomized.getBoolean(c1));
        assertTrue(disableGradient.getBoolean(null));

        Object c2 = colorCls.getConstructor().newInstance();
        colorName.set(c2, "Clear Key");
        assertEquals(0x00445566, ((Integer) getColorInteger.invoke(c2)).intValue());
        assertFalse(isCustomized.getBoolean(c2));

        Object c3 = colorCls.getConstructor().newInstance();
        colorName.set(c3, "Unlisted");
        assertEquals(0xFFAABBCC, ((Integer) getColorInteger.invoke(c3)).intValue());
        assertFalse(isCustomized.getBoolean(c3));

        OperatingSystemMXBean osBean = ManagementFactory.getOperatingSystemMXBean();
        if (osBean instanceof UnixOperatingSystemMXBean) {
            UnixOperatingSystemMXBean unix = (UnixOperatingSystemMXBean) osBean;
            long before = unix.getOpenFileDescriptorCount();
            for (int i = 0; i < 5_000; i++) {
                Object ephemeral = colorCls.getConstructor().newInstance();
                colorName.set(ephemeral, "Panel body");
                assertEquals(0xFF112233, ((Integer) getColorInteger.invoke(ephemeral)).intValue());
            }
            long after = unix.getOpenFileDescriptorCount();
            assertTrue(after - before <= 2, "Expected zero FD leak, delta was " + (after - before));
        }
    }

    @Test
    void patchesPre52ColorClassWithFloatChannels() throws Exception {
        ClassNode colorNode = buildSyntheticPre52ColorClass("test/FakeColorPre52");
        HashMap<String, ClassNode> nodes = new HashMap<>();
        nodes.put(colorNode.name, colorNode);

        ColorPatchClass patcher = new ColorPatchClass(nodes);
        patcher.patch();

        byte[] patchedColorBytes = serializeAndVerify(colorNode, nodes);

        Path theme = temp.resolve("theme.bte");
        Files.write(theme, "Panel body: #ff800080\n".getBytes(StandardCharsets.UTF_8));

        ByteArrayClassLoader loader = new ByteArrayClassLoader(getClass().getClassLoader());
        loader.define("test.FakeColorPre52", patchedColorBytes);

        Class<?> colorCls = loader.loadClass("test.FakeColorPre52");
        colorCls.getField("themeFilePath").set(null, theme.toString());

        Object instance = colorCls.getConstructor().newInstance();
        colorCls.getField("colorName").set(instance, "Panel body");
        float red = ((Float) colorCls.getMethod("getRed").invoke(instance)).floatValue();

        assertEquals(1.0f, red, 0.001f);
        assertEquals(128f / 255f, colorCls.getField("g").getFloat(instance), 0.001f);
        assertEquals(0.0f, colorCls.getField("b").getFloat(instance), 0.001f);
        assertEquals(128f / 255f, colorCls.getField("a").getFloat(instance), 0.001f);
        assertTrue(colorCls.getField("isCustomized").getBoolean(instance));
    }

    @Test
    void migratesLegacyBufferedReaderLeakAndInvertedTryCatchBlocks() {
        ClassNode legacyNode = buildLegacyPatchedPost52ColorClass("test/LegacyPatchedColor");
        HashMap<String, ClassNode> nodes = new HashMap<>();
        nodes.put(legacyNode.name, legacyNode);

        ColorPatchClass patcher = new ColorPatchClass(nodes);
        assertTrue(patcher.migrateFromPreviousVersions());
        assertTrue(JarNode.getModifiedNodes().containsKey(legacyNode.name));

        MethodNode getColorInteger = legacyNode.methods.stream()
                .filter(m -> m.name.equals("getColorInteger"))
                .findFirst()
                .orElseThrow(AssertionError::new);

        // First tryCatchBlock should now be Throwable, not IOException
        assertEquals("java/lang/Throwable", getColorInteger.tryCatchBlocks.get(0).type);
        assertEquals("java/io/IOException", getColorInteger.tryCatchBlocks.get(1).type);

        // Verify the GOTO before close() now targets the label immediately preceding ALOAD br; close()
        JumpInsnNode gotoInsn = null;
        LabelNode closeLabel = null;
        for (int i = 0; i < getColorInteger.instructions.size(); i++) {
            AbstractInsnNode insn = getColorInteger.instructions.get(i);
            if (insn instanceof MethodInsnNode && ((MethodInsnNode) insn).owner.equals("java/io/BufferedReader")) {
                closeLabel = (LabelNode) getColorInteger.instructions.get(i - 3);
                gotoInsn = (JumpInsnNode) getColorInteger.instructions.get(i - 4);
                break;
            }
        }
        assertNotNull(gotoInsn);
        assertSame(closeLabel, gotoInsn.label);

        assertDoesNotThrow(() -> serializeAndVerify(legacyNode, nodes));
    }

    private static byte[] serializeAndVerify(ClassNode cn, HashMap<String, ClassNode> nodes) {
        ClassWriter cw = new CustomClassWriter(ClassWriter.COMPUTE_FRAMES, nodes);
        cn.accept(cw);
        byte[] bytes = cw.toByteArray();
        ClassReader cr = new ClassReader(bytes);
        CheckClassAdapter cca = new CheckClassAdapter(new ClassNode(), false);
        cr.accept(cca, 0);
        return bytes;
    }

    private static ClassNode buildSyntheticPost52ColorClass(String internalName) {
        ClassNode cn = new ClassNode();
        cn.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);
        cn.fields.add(new FieldNode(Opcodes.ACC_PRIVATE | Opcodes.ACC_FINAL, "argb", "I", null, null));

        // Constructor: this.argb = 0xFFAABBCC
        MethodNode init = new MethodNode(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        init.instructions.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false));
        init.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        init.instructions.add(new LdcInsnNode(0xFFAABBCC));
        init.instructions.add(new FieldInsnNode(Opcodes.PUTFIELD, internalName, "argb", "I"));
        init.instructions.add(new InsnNode(Opcodes.RETURN));
        init.maxStack = 2;
        init.maxLocals = 1;
        cn.methods.add(init);

        // Unused method containing "transparent"
        MethodNode m0 = new MethodNode(Opcodes.ACC_PUBLIC, "getAlpha", "()I", null, null);
        m0.instructions.add(new LdcInsnNode("transparent"));
        m0.instructions.add(new InsnNode(Opcodes.POP));
        m0.instructions.add(new InsnNode(Opcodes.ICONST_0));
        m0.instructions.add(new InsnNode(Opcodes.IRETURN));
        m0.maxStack = 1;
        m0.maxLocals = 1;
        cn.methods.add(m0);

        // 2nd ()I method
        MethodNode m1 = new MethodNode(Opcodes.ACC_PUBLIC, "getRed", "()I", null, null);
        m1.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        m1.instructions.add(new FieldInsnNode(Opcodes.GETFIELD, internalName, "argb", "I"));
        m1.instructions.add(new IntInsnNode(Opcodes.BIPUSH, 16));
        m1.instructions.add(new InsnNode(Opcodes.ISHR));
        m1.instructions.add(new InsnNode(Opcodes.IRETURN));
        m1.maxStack = 2;
        m1.maxLocals = 1;
        cn.methods.add(m1);

        // getColorHex ()Ljava/lang/String; containing "#"
        MethodNode hex = new MethodNode(Opcodes.ACC_PUBLIC, "toHex", "()Ljava/lang/String;", null, null);
        hex.instructions.add(new LdcInsnNode("#"));
        hex.instructions.add(new InsnNode(Opcodes.ARETURN));
        hex.maxStack = 1;
        hex.maxLocals = 1;
        cn.methods.add(hex);

        // convertRGBtoInt (FFFF)I
        MethodNode conv = new MethodNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "pack", "(FFFF)I", null, null);
        conv.instructions.add(new InsnNode(Opcodes.ICONST_0));
        conv.instructions.add(new InsnNode(Opcodes.IRETURN));
        conv.maxStack = 1;
        conv.maxLocals = 4;
        cn.methods.add(conv);

        return cn;
    }

    private static ClassNode buildSyntheticPre52ColorClass(String internalName) {
        ClassNode cn = new ClassNode();
        cn.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);
        cn.fields.add(new FieldNode(Opcodes.ACC_PRIVATE | Opcodes.ACC_FINAL, "r", "F", null, null));
        cn.fields.add(new FieldNode(Opcodes.ACC_PRIVATE | Opcodes.ACC_FINAL, "g", "F", null, null));
        cn.fields.add(new FieldNode(Opcodes.ACC_PRIVATE | Opcodes.ACC_FINAL, "b", "F", null, null));
        cn.fields.add(new FieldNode(Opcodes.ACC_PRIVATE | Opcodes.ACC_FINAL, "a", "F", null, null));

        MethodNode init = new MethodNode(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        init.instructions.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false));
        init.instructions.add(new InsnNode(Opcodes.RETURN));
        init.maxStack = 1;
        init.maxLocals = 1;
        cn.methods.add(init);

        MethodNode m0 = new MethodNode(Opcodes.ACC_PUBLIC, "getUnused", "()F", null, null);
        m0.instructions.add(new LdcInsnNode("transparent"));
        m0.instructions.add(new InsnNode(Opcodes.POP));
        m0.instructions.add(new InsnNode(Opcodes.FCONST_0));
        m0.instructions.add(new InsnNode(Opcodes.FRETURN));
        m0.maxStack = 1;
        m0.maxLocals = 1;
        cn.methods.add(m0);

        MethodNode getRed = new MethodNode(Opcodes.ACC_PUBLIC, "getRed", "()F", null, null);
        getRed.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        getRed.instructions.add(new FieldInsnNode(Opcodes.GETFIELD, internalName, "r", "F"));
        getRed.instructions.add(new InsnNode(Opcodes.FRETURN));
        getRed.maxStack = 1;
        getRed.maxLocals = 1;
        cn.methods.add(getRed);

        MethodNode hex = new MethodNode(Opcodes.ACC_PUBLIC, "toHex", "()Ljava/lang/String;", null, null);
        hex.instructions.add(new LdcInsnNode("#"));
        hex.instructions.add(new InsnNode(Opcodes.ARETURN));
        hex.maxStack = 1;
        hex.maxLocals = 1;
        cn.methods.add(hex);

        return cn;
    }

    private static ClassNode buildLegacyPatchedPost52ColorClass(String internalName) {
        ClassNode cn = buildSyntheticPost52ColorClass(internalName);
        cn.fields.add(new FieldNode(Opcodes.ACC_PUBLIC, "colorName", "Ljava/lang/String;", null, null));
        cn.fields.add(new FieldNode(Opcodes.ACC_PUBLIC, "lastColorFetch", "J", null, null));
        cn.fields.add(new FieldNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "themeFilePath", "Ljava/lang/String;", null, null));
        cn.fields.add(new FieldNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "disableGradient", "Z", null, null));
        cn.fields.add(new FieldNode(Opcodes.ACC_PUBLIC, "isCustomized", "Z", null, null));

        MethodNode m = new MethodNode(Opcodes.ACC_PUBLIC, "getColorInteger", "()I", null, null);
        LabelNode tryStartA = new LabelNode();
        LabelNode tryStartB = new LabelNode();
        LabelNode closeLabel = new LabelNode();
        LabelNode tryEndB = new LabelNode();
        LabelNode tryHandlerB = new LabelNode();
        LabelNode tryEndA = new LabelNode();
        LabelNode tryHandlerA = new LabelNode();
        LabelNode returnLabel = new LabelNode();

        InsnList il = m.instructions;
        il.add(tryStartA);
        il.add(new InsnNode(Opcodes.ACONST_NULL));
        il.add(new VarInsnNode(Opcodes.ASTORE, 1));
        il.add(tryStartB);
        il.add(new JumpInsnNode(Opcodes.GOTO, returnLabel)); // Buggy jump skipping close()!
        il.add(closeLabel);
        il.add(new FrameNode(Opcodes.F_APPEND, 1, new Object[]{"java/io/BufferedReader"}, 0, null));
        il.add(new VarInsnNode(Opcodes.ALOAD, 1));
        il.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/io/BufferedReader", "close", "()V", false));
        il.add(tryEndB);
        il.add(new JumpInsnNode(Opcodes.GOTO, tryEndA));
        il.add(tryHandlerB);
        il.add(new VarInsnNode(Opcodes.ASTORE, 2));
        il.add(new VarInsnNode(Opcodes.ALOAD, 2));
        il.add(new InsnNode(Opcodes.ATHROW));
        il.add(tryEndA);
        il.add(new JumpInsnNode(Opcodes.GOTO, returnLabel));
        il.add(tryHandlerA);
        il.add(new VarInsnNode(Opcodes.ASTORE, 2));
        il.add(returnLabel);
        il.add(new VarInsnNode(Opcodes.ALOAD, 0));
        il.add(new FieldInsnNode(Opcodes.GETFIELD, internalName, "argb", "I"));
        il.add(new InsnNode(Opcodes.IRETURN));

        // Inverted order: IOException before Throwable
        m.tryCatchBlocks.add(new TryCatchBlockNode(tryStartA, tryEndA, tryHandlerA, "java/io/IOException"));
        m.tryCatchBlocks.add(new TryCatchBlockNode(tryStartB, tryEndB, tryHandlerB, "java/lang/Throwable"));
        m.maxStack = 2;
        m.maxLocals = 3;
        cn.methods.add(m);
        return cn;
    }

    private static class ByteArrayClassLoader extends ClassLoader {
        ByteArrayClassLoader(ClassLoader parent) {
            super(parent);
        }

        void define(String name, byte[] bytes) {
            defineClass(name, bytes, 0, bytes.length);
        }
    }
}
