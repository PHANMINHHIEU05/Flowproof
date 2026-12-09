package io.flowproof.agent;

import static net.bytebuddy.jar.asm.Opcodes.*;

/** Không giữ hoặc serialize operand, chỉ gửi kết quả của phép so sánh. */
public final class BranchProbe {
    public static void integers(int left, int right, int opcode, int site, int line) {
        boolean taken;
        switch (opcode) {
            case IFEQ: case IF_ICMPEQ: taken = left == right; break;
            case IFNE: case IF_ICMPNE: taken = left != right; break;
            case IFLT: case IF_ICMPLT: taken = left < right; break;
            case IFLE: case IF_ICMPLE: taken = left <= right; break;
            case IFGT: case IF_ICMPGT: taken = left > right; break;
            case IFGE: case IF_ICMPGE: taken = left >= right; break;
            default: return;
        }
        TraceRecorder.branch(site, line, taken);
    }

    public static void references(Object left, Object right, int opcode, int site, int line) {
        boolean equality = opcode == IFNULL || opcode == IF_ACMPEQ;
        TraceRecorder.branch(site, line, equality == (left == right));
    }
}
