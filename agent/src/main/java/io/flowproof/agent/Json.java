package io.flowproof.agent;

/** Encoder chỉ cho schema của agent; không ghi argument, return value hay exception message. */
final class Json {
    static String quote(String value) {
        if (value == null) return "null";
        // Tên class/method và descriptor thường không cần escape.
        int first = 0;
        while (first < value.length()) {
            char c = value.charAt(first);
            if (c == '"' || c == '\\' || c < 32 || Character.isSurrogate(c)) break;
            first++;
        }
        if (first == value.length()) return '"' + value + '"';
        var result = new StringBuilder("\"");
        result.append(value, 0, first);
        for (int i = first; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '"' || c == '\\') result.append('\\').append(c);
            else if (c < 32 || Character.isSurrogate(c)) result.append(String.format("\\u%04x", (int) c));
            else result.append(c);
        }
        return result.append('"').toString();
    }
}
