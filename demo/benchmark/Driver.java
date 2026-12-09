package benchmark;

import benchmark.work.Work;

public class Driver {
    private static long batch() {
        long sum = 0;
        for (int i = 0; i < 1000; i++) sum += Work.cost(i);
        return sum;
    }

    public static void main(String[] args) {
        // Warm-up nằm ngoài khoảng đo workload, vẫn được ghi vào trace.
        if (batch() != 2496500L) throw new AssertionError("warm-up checksum");
        long start = System.nanoTime();
        int batches = args.length == 0 ? 1 : Integer.parseInt(args[0]);
        long result = 0;
        for (int i = 0; i < batches; i++) result += batch();
        long elapsed = System.nanoTime() - start;
        if (result != 2496500L * batches) throw new AssertionError("measurement checksum");
        java.util.logging.Logger.getLogger("benchmark").info("batch_ns=" + elapsed);
    }
}
