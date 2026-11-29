package dev.berikai.BitwigTheme.core.impl;

import dev.berikai.BitwigTheme.Main;
import dev.berikai.BitwigTheme.asm.JarNode;
import dev.berikai.BitwigTheme.core.PatchClass;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

import java.util.HashMap;

public class TunerPatchClass extends PatchClass {
    private static final String SKSL_FS_INTERNAL = "com/bitwig/graphics/skia/SkslFileSystem";

    public TunerPatchClass(HashMap<String, ClassNode> classNodes) {
        super(classNodes, "TunerClass");

        ClassNode skslFs = classNodes.get(SKSL_FS_INTERNAL);
        if (skslFs == null) {
            System.out.println("NOTE: SkslFileSystem not found (normal for Bitwig < 6.1).");
            return;
        }

        findMethodNode(skslFs);
        if (this.methodNode == null) {
            System.out.println("WARNING: SkslFileSystem.getShaderSource(String) not found.");
            return;
        }

        this.classNode = skslFs;
        PatchClass.mappings.put("TunerClass", this.classNode.name);
        JarNode.getModifiedNodes().put(this.classNode.name, this.classNode);
        JarNode.getComputeMaxNodes().add(this.classNode.name);
        System.out.println(" -> Found Bitwig 6.1+ SkSL shader loader (" + this.classNode.name + "." + this.methodNode.name + ").");
    }

    @Override
    protected void findMethodNode() {
        // Handled in findMethodNode(ClassNode)
    }

    private void findMethodNode(ClassNode skslFs) {
        for (MethodNode mn : skslFs.methods) {
            if ((mn.access & Opcodes.ACC_STATIC) != 0
                    && "getShaderSource".equals(mn.name)
                    && "(Ljava/lang/String;)Ljava/lang/String;".equals(mn.desc)) {
                this.methodNode = mn;
                return;
            }
        }
    }

    @Override
    public void patch() {
        if (this.classNode == null || this.methodNode == null) {
            return;
        }

        String themePath = Main.getThemeConfigPath();
        int tmpSlot = Math.max(this.methodNode.maxLocals, 2);
        this.methodNode.maxLocals = tmpSlot + 1;

        int hookedReturns = 0;
        for (AbstractInsnNode insn : this.methodNode.instructions.toArray()) {
            if (insn.getOpcode() == Opcodes.ARETURN) {
                InsnList hook = new InsnList();
                hook.add(new VarInsnNode(Opcodes.ASTORE, tmpSlot));
                hook.add(new LdcInsnNode(themePath));
                hook.add(new VarInsnNode(Opcodes.ALOAD, 0));
                hook.add(new VarInsnNode(Opcodes.ALOAD, tmpSlot));
                hook.add(new MethodInsnNode(
                        Opcodes.INVOKESTATIC,
                        ColorPatchClass.THEME_CACHE_INTERNAL,
                        "patchSkslShader",
                        "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;",
                        false
                ));
                this.methodNode.instructions.insertBefore(insn, hook);
                hookedReturns++;
            }
        }

        System.out.println(" -> Successfully patched SkslFileSystem.getShaderSource for Tuner shaders (" + hookedReturns + " return site(s)).");
    }
}
