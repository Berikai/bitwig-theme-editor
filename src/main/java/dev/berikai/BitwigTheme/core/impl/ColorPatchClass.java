package dev.berikai.BitwigTheme.core.impl;

import dev.berikai.BitwigTheme.asm.JarNode;
import dev.berikai.BitwigTheme.core.PatchClass;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

public class ColorPatchClass extends PatchClass {
    // There is two type of color classes in Bitwig Studio, pre 5.2 and post 5.2
    // The difference is that in post 5.2 color is stored as an integer value instead of 4 different float values for RGBA
    // Pre 5.2: 0
    // Post 5.2: 1
    private static final int TYPE_PRE_5_2 = 0;
    private static final int TYPE_POST_5_2 = 1;
    private int colorClassType;

    public ColorPatchClass(HashMap<String, ClassNode> classNodes) {
        // Call super class constructor
        super(classNodes, "ColorClass");

        // Find the class that contains the string "transparent" (lowercase matters)
        // Color class is the only class that has this string, which makes our lives easier
        // Note: transparent is not seem like such a unique identifier word though, let's hope it won't cause any issues in future releases
        findClassNode("transparent");

        // If classNode is null, inform the user
        if (classNode == null) {
            System.out.println("ERROR: Color class not found. Your Bitwig Studio version may not be supported.");
            System.out.println(" -> Known working versions: 4.x, 5.x, 6.x");
            // Let the program crash, since we can't proceed without this class
        }

        // Determine the type of color class
        findColorClassType();

        // Find method names and nodes that we will be using in the bytecode
        findMappingMethods();

        // Find the method node that returns red color value
        findMethodNode();
    }

    // Determine the type of color class by checking its fields
    private void findColorClassType() {
        int type = ColorPatchClass.TYPE_PRE_5_2;
        int floatFieldCount = 0;

        for (FieldNode field : classNode.fields) {
            // If we find an integer field, it's the new color class type
            if (field.desc.equals("I")) {
                type = ColorPatchClass.TYPE_POST_5_2;
                PatchClass.mappings.put("ColorClass.colorIntegerValue", field.name);

                // Remove final and make field public so it can be mutated and accessed safely
                field.access = (field.access & ~(Opcodes.ACC_PRIVATE | Opcodes.ACC_PROTECTED | Opcodes.ACC_FINAL)) | Opcodes.ACC_PUBLIC;
                break;
            }

            // If we find a float fields, it's the old color class type
            if (field.desc.equals("F")) {
                String floatFieldName;
                switch (floatFieldCount) {
                    case 0:
                        floatFieldName = "redValue";
                        break;
                    case 1:
                        floatFieldName = "greenValue";
                        break;
                    case 2:
                        floatFieldName = "blueValue";
                        break;
                    case 3:
                        floatFieldName = "alphaValue";
                        break;
                    default:
                        this.colorClassType = type;
                        return;
                }

                PatchClass.mappings.put("ColorClass." + floatFieldName, field.name);

                // Remove final and make field public so it can be mutated and accessed safely
                field.access = (field.access & ~(Opcodes.ACC_PRIVATE | Opcodes.ACC_PROTECTED | Opcodes.ACC_FINAL)) | Opcodes.ACC_PUBLIC;

                floatFieldCount++;
            }
        }
        this.colorClassType = type;
    }

    private void findMappingMethods() {
        // Iterate through all the methods of class
        outer: for (MethodNode getColorHexMethod : classNode.methods) {
            // Check if the description aligns with our target method: getColorHex ()Ljava/lang/String;
            if (getColorHexMethod.access == Opcodes.ACC_PUBLIC && getColorHexMethod.desc.equals("()Ljava/lang/String;")) {
                // Iterate through instructions
                InsnList insnList = getColorHexMethod.instructions;
                for(int i = 0; i < insnList.size(); i++) {
                    AbstractInsnNode insnNode = insnList.get(i);
                    // If it has the string "#", we have found our method
                    if (insnNode.getOpcode() == Opcodes.LDC && ((LdcInsnNode) insnNode).cst.equals("#")) {
                        PatchClass.mappings.put("ColorClass.getColorHex", getColorHexMethod.name);
                        break outer;
                    }
                }
            }
        }

        // If color class type is pre 5.2, we don't need to find convertRGBtoInt method
        if (colorClassType == ColorPatchClass.TYPE_PRE_5_2) return;

        // Iterate through all the methods of class to find convertRGBtoInt method
        for (MethodNode getColorHexMethod : classNode.methods) {
            // Check if the description aligns with our target method: public static int convertRGBtoInt(float alpha, float red, float green, float blue)
            if (getColorHexMethod.access == (Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC) && getColorHexMethod.desc.equals("(FFFF)I")) {
                PatchClass.mappings.put("ColorClass.convertRGBtoInt", getColorHexMethod.name);
                break;
            }
        }

    }

    // Find the method that returns red value
    protected void findMethodNode() {
        // Check if the class is already patched by looking for colorName field
        // We need this step to support re-patching on already patched classes (for handling migration cases)
        // This is a messy approach, findMethodNode should ideally be idempotent, but oh well...
        boolean alreadyPatched = false;
        for (FieldNode field : classNode.fields) {
            if (field.name.equals("colorName") && field.desc.equals("Ljava/lang/String;")) {
                alreadyPatched = true;
                break;
            }
        }

        // If version is Post 5.2 and already patched, locate the injected getColorInteger() method
        if (colorClassType == ColorPatchClass.TYPE_POST_5_2 && alreadyPatched) {
            for (MethodNode mn : classNode.methods) {
                if (mn.name.equals("getColorInteger") && mn.desc.equals("()I")) {
                    methodNode = mn;
                    PatchClass.mappings.put("ColorClass.getColorMethod", methodNode.name);
                    PatchClass.mappings.put("ColorClass.getColorDesc", methodNode.desc);
                    return;
                }
            }
        }

        // If version is Post 5.2, we don't need to patch getRed(), instead we will create our own getColorInteger()
        if (colorClassType == ColorPatchClass.TYPE_POST_5_2 && !alreadyPatched) {
            MethodNode getColorIntegerMethod = new MethodNode(Opcodes.ACC_PUBLIC, "getColorInteger", "()I", null, null);
            InsnList il = new InsnList();

            // The method will be like this:
            // public int getColorInteger() {
            //     return this.colorIntegerValue;
            // }
            il.add(new VarInsnNode(Opcodes.ALOAD, 0/*this*/));
            il.add(new FieldInsnNode(Opcodes.GETFIELD, PatchClass.mappings.get("ColorClass"), PatchClass.mappings.get("ColorClass.colorIntegerValue"), "I"));
            il.add(new InsnNode(Opcodes.IRETURN));

            getColorIntegerMethod.instructions = il;
            getColorIntegerMethod.maxStack = 1; // Max stack size is 1, because we only load one integer onto the stack
            getColorIntegerMethod.maxLocals = 1; // Max locals is 1, because we only have "this" as local variable

            // Add the new method to class
            classNode.methods.add(getColorIntegerMethod);

            methodNode = getColorIntegerMethod;

            PatchClass.mappings.put("ColorClass.getColorMethod", methodNode.name);
            PatchClass.mappings.put("ColorClass.getColorDesc", methodNode.desc);

            return; // <<<
        }

        // ^^^ We returned above so that the below code only works with pre 5.2 color class ^^^
        // But the below code should work with both versions anyway
        // So, I left "colorClassType == ColorPatchClass.TYPE_PRE_5_2" ternary operations in the code below for future reference,
        // if anything breaks with above approach, just in case

        int methodCounter = 0;
        for (MethodNode mn : classNode.methods) {
            // Check if the method is public and returns float or int based on color class type
            // Pre 5.2: public float getRed()
            // 5.2+: public int getRed()
            if ((mn.access & Opcodes.ACC_PUBLIC) != 0 && mn.desc.equals(colorClassType == ColorPatchClass.TYPE_PRE_5_2 ? "()F" : "()I")) {
                // Increment method counter, the 2nd method that matches this criteria is getRed()
                if (methodCounter != 1) {
                    methodCounter++;
                } else {
                    methodNode = mn;
                    PatchClass.mappings.put("ColorClass.getColorMethod", methodNode.name);
                    PatchClass.mappings.put("ColorClass.getColorDesc", methodNode.desc);
                    break;
                }
            }
        }
    }

    private void createBytecodeFields() {
        // Add a new field to class to store color name
        classNode.fields.add(new FieldNode(Opcodes.ACC_PUBLIC, "colorName", "Ljava/lang/String;", null, null));

        // Add a new field to class to store last fetch timestamp
        // This will be used to prevent excessive file reads, *hopefully* it'll be enough to prevent performance issues
        classNode.fields.add(new FieldNode(Opcodes.ACC_PUBLIC, "lastColorFetch", "J", null, null));

        // Create a field to store the theme file path
        classNode.fields.add(new FieldNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "themeFilePath", "Ljava/lang/String;", null, null));

        // Create a field to disable gradient
        classNode.fields.add(new FieldNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "disableGradient", "Z", null, null));

        // Create a field to indicate whether color was customized in theme.bte
        classNode.fields.add(new FieldNode(Opcodes.ACC_PUBLIC, "isCustomized", "Z", null, null));
    }

    public static final String THEME_CACHE_INTERNAL = "dev/berikai/BitwigTheme/runtime/ThemeCache";

    // The code we will inject here to the found method is responsible for reading "theme.bte"
    // via the shared ThemeCache helper class
    public void patch() {
        registerThemeCacheClass();

        // Create new fields in Color class to store color name and last fetch timestamp
        createBytecodeFields();

        // We need to wrap field access to color values (red value or integer value)
        // NOTE: This has to be called before writing new bytecode to original getRed() method
        wrapColorFieldAccess();

        // Insert bytecode to disable gradient color if the static field is set to true
        disableGradientColor();

        // Create a new instruction list to write new bytecode on
        InsnList exportIl = new InsnList();
        writeBytecode(exportIl);

        // Insert new instructions before original method body
        methodNode.instructions.insert(exportIl);
        methodNode.maxStack = Math.max(methodNode.maxStack, 4);
    }

    private void registerThemeCacheClass() {
        String resourcePath = "/" + THEME_CACHE_INTERNAL + ".class";
        try (InputStream is = ColorPatchClass.class.getResourceAsStream(resourcePath)) {
            if (is == null) {
                throw new IllegalStateException("Missing compiled helper class resource: " + resourcePath);
            }
            JarNode.getInjectedClasses().put(THEME_CACHE_INTERNAL, JarNode.readAllBytesFromInputStream(is));
        } catch (IOException e) {
            throw new IllegalStateException("Failed to load compiled helper class: " + resourcePath, e);
        }
    }

    /**
     * In-place migration for JARs patched by older releases (2.1.0 - 2.4.0) that still
     * contain the inline BufferedReader bytecode with the missing close() jump and inverted
     * tryCatchBlocks order.
     */
    public boolean migrateFromPreviousVersions() {
        if (classNode == null || methodNode == null) {
            return false;
        }

        boolean madeChanges = false;
        InsnList insns = methodNode.instructions;

        for (int i = 0; i < insns.size(); i++) {
            AbstractInsnNode insn = insns.get(i);
            if (insn.getOpcode() == Opcodes.INVOKEVIRTUAL && insn instanceof MethodInsnNode) {
                MethodInsnNode minsn = (MethodInsnNode) insn;
                if (!"java/io/BufferedReader".equals(minsn.owner)
                        || !"close".equals(minsn.name)
                        || !"()V".equals(minsn.desc)) {
                    continue;
                }

                // Walk backward past metadata to find ALOAD brSlot
                int j = i - 1;
                while (j >= 0 && isMetadataNode(insns.get(j))) {
                    j--;
                }
                if (j < 0 || insns.get(j).getOpcode() != Opcodes.ALOAD) {
                    continue;
                }

                // Walk backward from ALOAD brSlot to find the preceding LabelNode and real instruction
                LabelNode closeLabel = null;
                int k = j - 1;
                while (k >= 0 && isMetadataNode(insns.get(k))) {
                    if (insns.get(k) instanceof LabelNode) {
                        closeLabel = (LabelNode) insns.get(k);
                    }
                    k--;
                }

                if (k >= 0 && closeLabel != null && insns.get(k).getOpcode() == Opcodes.GOTO) {
                    JumpInsnNode gotoInsn = (JumpInsnNode) insns.get(k);
                    if (gotoInsn.label != closeLabel) {
                        gotoInsn.label = closeLabel;
                        madeChanges = true;
                    }
                }
            }
        }

        // Fix inverted exception table order: inner Throwable handlers must precede outer IOException handlers
        if (methodNode.tryCatchBlocks != null && methodNode.tryCatchBlocks.size() > 1) {
            List<TryCatchBlockNode> throwableBlocks = new ArrayList<>();
            List<TryCatchBlockNode> otherBlocks = new ArrayList<>();
            boolean seenIOException = false;
            boolean needsReorder = false;

            for (TryCatchBlockNode tcb : methodNode.tryCatchBlocks) {
                if ("java/io/IOException".equals(tcb.type)) {
                    seenIOException = true;
                    otherBlocks.add(tcb);
                } else if ("java/lang/Throwable".equals(tcb.type)) {
                    if (seenIOException) {
                        needsReorder = true;
                    }
                    throwableBlocks.add(tcb);
                } else {
                    otherBlocks.add(tcb);
                }
            }

            if (needsReorder) {
                methodNode.tryCatchBlocks.clear();
                methodNode.tryCatchBlocks.addAll(throwableBlocks);
                methodNode.tryCatchBlocks.addAll(otherBlocks);
                madeChanges = true;
            }
        }

        if (madeChanges) {
            JarNode.getModifiedNodes().put(classNode.name, classNode);
            System.out.println(" -> Migrated legacy ColorClass bytecode to fix BufferedReader file descriptor leak.");
            System.out.println(" -> Tip: Restore bitwig.jar.bak and re-patch to upgrade to the zero-overhead ThemeCache.");
        }

        return madeChanges;
    }

    private static boolean isMetadataNode(AbstractInsnNode node) {
        return node instanceof LabelNode || node instanceof LineNumberNode || node instanceof FrameNode;
    }

    // --------- Bytecode writing section ---------

    private void disableGradientColor() {
        // Find gradient methods and patch them to disable gradient
        // We will do this by searching for methods that use 360f constant and fadd, fsub opcodes
        for (MethodNode mn : classNode.methods) {
            // Skip if the method doesn't return color instance
            if (!mn.desc.endsWith(")L" + PatchClass.mappings.get("ColorClass") + ";")) continue;

            InsnList il = mn.instructions;
            boolean have360 = false;
            boolean havefadd = false;
            boolean havefsub = false;

            for (int i = 0; i < il.size(); i++) {
                AbstractInsnNode insnNode = il.get(i);
                // If instruction is a field access
                if (insnNode.getOpcode() == Opcodes.LDC && ((LdcInsnNode) insnNode).cst.equals(360f)) have360 = true;
                if (insnNode.getOpcode() == Opcodes.FADD) havefadd = true;
                if (insnNode.getOpcode() == Opcodes.FSUB) havefsub = true;
            }

            if (have360 && havefadd && havefsub) {
                // If this.disableGradient is true, return 'this'
                InsnList newIl = new InsnList();
                LabelNode labelNode_A = new LabelNode();
                newIl.add(new FieldInsnNode(Opcodes.GETSTATIC, PatchClass.mappings.get("ColorClass"), "disableGradient", "Z"));
                newIl.add(new JumpInsnNode(Opcodes.IFEQ, labelNode_A));
                newIl.add(new VarInsnNode(Opcodes.ALOAD, 0/*this*/));
                newIl.add(new InsnNode(Opcodes.ARETURN));
                newIl.add(labelNode_A);
                il.insert(newIl);
            }
        }
    }

    // We need to wrap field access to color values (red, green, blue, alpha or integer value)
    // That's because some of the UI elements doesn't call getRed(), getGreen() etc. methods, instead they access the fields with other internal Color class methods
    // What we are gonna do is:
    // For Pre 5.2: We will replace all color related field accesses with calls to getRed()
    // For Post 5.2: We will replace all color related field accesses with calls to getColorInteger(), that we create
    private void wrapColorFieldAccess() {
        // Now we need to replace all field accesses to redValue, greenValue, blueValue and alphaValue fields with calls to our new methods
        for (MethodNode mn : classNode.methods) {
            if (mn.name.equals(methodNode.name) && mn.desc.equals(methodNode.desc)) {
                // Skip the method we are injecting code to, because we don't want to replace field accesses in there
                continue;
            }

            InsnList il = mn.instructions;
            for (int i = 0; i < il.size(); i++) {
                AbstractInsnNode insnNode = il.get(i);
                // If instruction is a field access
                if (insnNode.getOpcode() == Opcodes.GETFIELD) {
                    FieldInsnNode fieldInsnNode = (FieldInsnNode) insnNode;
                    // Check if it's one of the color fields
                    if (fieldInsnNode.owner.equals(PatchClass.mappings.get("ColorClass")) && fieldInsnNode.desc.equals(colorClassType == ColorPatchClass.TYPE_PRE_5_2 ? "F" : "I")) {
                        String methodName = null;

                        // If it's a color field, determine which method to call instead
                        if (fieldInsnNode.name.equals(colorClassType == ColorPatchClass.TYPE_PRE_5_2 ? PatchClass.mappings.get("ColorClass.redValue") : PatchClass.mappings.get("ColorClass.colorIntegerValue"))) methodName = methodNode.name;

                        if (methodName != null) {
                            // Replace field access with method call
                            MethodInsnNode methodInsnNode = new MethodInsnNode(Opcodes.INVOKEVIRTUAL, PatchClass.mappings.get("ColorClass"), methodName, colorClassType == ColorPatchClass.TYPE_PRE_5_2 ? "()F" : "()I", false);
                            il.set(insnNode, methodInsnNode);
                        }
                    }
                }
            }
        }
    }

    // Write bytecode that delegates theme.bte lookup and caching to ThemeCache
    private void writeBytecode(InsnList il) {
        String colorClassName = PatchClass.mappings.get("ColorClass");
        LabelNode returnLabel = new LabelNode();
        LabelNode notCustomizedLabel = new LabelNode();
        LabelNode setFalseLabel = new LabelNode();

        // if (this.colorName == null) goto returnLabel;
        il.add(new LabelNode());
        il.add(new VarInsnNode(Opcodes.ALOAD, 0));
        il.add(new FieldInsnNode(Opcodes.GETFIELD, colorClassName, "colorName", "Ljava/lang/String;"));
        il.add(new JumpInsnNode(Opcodes.IFNULL, returnLabel));

        // Integer boxed = ThemeCache.getColor(ColorClass.themeFilePath, this.colorName);
        il.add(new FieldInsnNode(Opcodes.GETSTATIC, colorClassName, "themeFilePath", "Ljava/lang/String;"));
        il.add(new VarInsnNode(Opcodes.ALOAD, 0));
        il.add(new FieldInsnNode(Opcodes.GETFIELD, colorClassName, "colorName", "Ljava/lang/String;"));
        il.add(new MethodInsnNode(Opcodes.INVOKESTATIC, THEME_CACHE_INTERNAL, "getColor", "(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/Integer;", false));
        int boxedSlot = methodNode.maxLocals++;
        il.add(new VarInsnNode(Opcodes.ASTORE, boxedSlot));

        // ColorClass.disableGradient = ThemeCache.isGradientDisabled();
        il.add(new MethodInsnNode(Opcodes.INVOKESTATIC, THEME_CACHE_INTERNAL, "isGradientDisabled", "()Z", false));
        il.add(new FieldInsnNode(Opcodes.PUTSTATIC, colorClassName, "disableGradient", "Z"));

        // if (boxed == null) { this.isCustomized = false; goto returnLabel; }
        il.add(new VarInsnNode(Opcodes.ALOAD, boxedSlot));
        il.add(new JumpInsnNode(Opcodes.IFNULL, notCustomizedLabel));

        // int argb = boxed.intValue();
        il.add(new VarInsnNode(Opcodes.ALOAD, boxedSlot));
        il.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/Integer", "intValue", "()I", false));
        int argbSlot = methodNode.maxLocals++;
        il.add(new VarInsnNode(Opcodes.ISTORE, argbSlot));

        if (colorClassType == ColorPatchClass.TYPE_POST_5_2) {
            il.add(new VarInsnNode(Opcodes.ALOAD, 0));
            il.add(new VarInsnNode(Opcodes.ILOAD, argbSlot));
            il.add(new FieldInsnNode(Opcodes.PUTFIELD, colorClassName, PatchClass.mappings.get("ColorClass.colorIntegerValue"), "I"));
        } else {
            appendChannelStore(il, colorClassName, PatchClass.mappings.get("ColorClass.redValue"), argbSlot, 16);
            appendChannelStore(il, colorClassName, PatchClass.mappings.get("ColorClass.greenValue"), argbSlot, 8);
            appendChannelStore(il, colorClassName, PatchClass.mappings.get("ColorClass.blueValue"), argbSlot, 0);
            appendChannelStore(il, colorClassName, PatchClass.mappings.get("ColorClass.alphaValue"), argbSlot, 24);
        }

        // this.isCustomized = ((argb >>> 24) != 0);
        il.add(new VarInsnNode(Opcodes.ALOAD, 0));
        il.add(new VarInsnNode(Opcodes.ILOAD, argbSlot));
        il.add(new IntInsnNode(Opcodes.BIPUSH, 24));
        il.add(new InsnNode(Opcodes.IUSHR));
        il.add(new JumpInsnNode(Opcodes.IFEQ, setFalseLabel));
        il.add(new InsnNode(Opcodes.ICONST_1));
        il.add(new FieldInsnNode(Opcodes.PUTFIELD, colorClassName, "isCustomized", "Z"));
        il.add(new JumpInsnNode(Opcodes.GOTO, returnLabel));

        il.add(notCustomizedLabel);
        il.add(new VarInsnNode(Opcodes.ALOAD, 0));
        il.add(setFalseLabel);
        il.add(new InsnNode(Opcodes.ICONST_0));
        il.add(new FieldInsnNode(Opcodes.PUTFIELD, colorClassName, "isCustomized", "Z"));

        il.add(returnLabel);
    }

    private static void appendChannelStore(InsnList il, String colorClassName, String fieldName, int argbSlot, int shift) {
        il.add(new VarInsnNode(Opcodes.ALOAD, 0));
        il.add(new VarInsnNode(Opcodes.ILOAD, argbSlot));
        if (shift > 0) {
            il.add(new IntInsnNode(Opcodes.BIPUSH, shift));
            il.add(new InsnNode(Opcodes.IUSHR));
        }
        il.add(new IntInsnNode(Opcodes.SIPUSH, 255));
        il.add(new InsnNode(Opcodes.IAND));
        il.add(new InsnNode(Opcodes.I2F));
        il.add(new LdcInsnNode(255.0f));
        il.add(new InsnNode(Opcodes.FDIV));
        il.add(new FieldInsnNode(Opcodes.PUTFIELD, colorClassName, fieldName, "F"));
    }
}
