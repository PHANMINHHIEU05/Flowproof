package io.flowproof.agent;

import net.bytebuddy.asm.AsmVisitorWrapper;
import net.bytebuddy.jar.asm.*;
import static net.bytebuddy.matcher.ElementMatchers.*;
import static net.bytebuddy.jar.asm.Opcodes.*;

/** Quan sát operand của lệnh IF trên stack; bytecode gốc vẫn tự quyết định hướng nhảy. */
final class BranchVisitor {
    static AsmVisitorWrapper create() {
        return new AsmVisitorWrapper.ForDeclaredMethods().method(
                isMethod().and(not(isAbstract())).and(not(isNative())).and(not(isSynthetic())).and(not(isBridge())),
                (type, method, next, context, pool, writerFlags, readerFlags) -> new MethodVisitor(ASM9, next) {
                    int site, line = -1;

                    @Override public void visitLineNumber(int number, Label label) {
                        line = number;
                        super.visitLineNumber(number, label);
                    }

                    @Override public void visitJumpInsn(int opcode, Label target) {
                        boolean integer = opcode >= IFEQ && opcode <= IF_ICMPLE;
                        boolean reference = opcode == IFNULL || opcode == IFNONNULL
                                || opcode == IF_ACMPEQ || opcode == IF_ACMPNE;
                        if (integer || reference) {
                            boolean pair = opcode >= IF_ICMPEQ && opcode <= IF_ACMPNE;
                            mv.visitInsn(pair ? DUP2 : DUP);
                            if (!pair) mv.visitInsn(integer ? ICONST_0 : ACONST_NULL);
                            mv.visitLdcInsn(opcode);
                            mv.visitLdcInsn(++site);
                            mv.visitLdcInsn(line);
                            mv.visitMethodInsn(INVOKESTATIC, "io/flowproof/agent/BranchProbe",
                                    integer ? "integers" : "references",
                                    integer ? "(IIIII)V" : "(Ljava/lang/Object;Ljava/lang/Object;III)V", false);
                        }
                        super.visitJumpInsn(opcode, target);
                    }
                }).writerFlags(ClassWriter.COMPUTE_MAXS);
    }
}
