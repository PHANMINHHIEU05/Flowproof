package benchmark.work;

public final class Work {
    // Một lần gọi và một quyết định nhánh cho mỗi phần tử đầu vào.
    public static int cost(int value) {
        if ((value & 1) == 0) return value * 7;
        return value * 3;
    }
}
