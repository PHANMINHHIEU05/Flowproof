package io.flowproof.runtime;

import java.util.ArrayList;
import java.util.List;

/** Chuyển JVM descriptor thành chữ ký Java để phân biệt overload và tìm source. */
public final class MethodIdentity {
    public static String signature(String owner, String method, String descriptor) {
        int[] cursor = {1};
        if (!descriptor.startsWith("(")) throw new IllegalArgumentException("Invalid descriptor: " + descriptor);
        List<String> parameters = new ArrayList<>();
        while (cursor[0] < descriptor.length() && descriptor.charAt(cursor[0]) != ')') {
            parameters.add(type(descriptor, cursor, false));
        }
        if (cursor[0] >= descriptor.length()) throw new IllegalArgumentException("Invalid descriptor");
        cursor[0]++;
        type(descriptor, cursor, true);
        if (cursor[0] != descriptor.length()) throw new IllegalArgumentException("Trailing descriptor data");
        return owner + "." + method + "(" + String.join(", ", parameters) + ")";
    }

    private static String type(String descriptor, int[] cursor, boolean allowVoid) {
        if (cursor[0] >= descriptor.length()) throw new IllegalArgumentException("Incomplete descriptor");
        char token = descriptor.charAt(cursor[0]++);
        switch (token) {
            case '[': return type(descriptor, cursor, false) + "[]";
            case 'L':
                int end = descriptor.indexOf(';', cursor[0]);
                if (end <= cursor[0]) throw new IllegalArgumentException("Invalid reference descriptor");
                String name = descriptor.substring(cursor[0], end).replace('/', '.');
                cursor[0] = end + 1;
                return name;
            case 'Z': return "boolean";
            case 'B': return "byte";
            case 'C': return "char";
            case 'S': return "short";
            case 'I': return "int";
            case 'J': return "long";
            case 'F': return "float";
            case 'D': return "double";
            case 'V': if (allowVoid) return "void";
            default: throw new IllegalArgumentException("Invalid descriptor token: " + token);
        }
    }
}
