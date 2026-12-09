package sample;

public class Scenario {
    public static void main(String[] args) throws Exception {
        Scenario scenario = new Scenario();
        if (scenario.add(2, 3) != 5 || !"ok".equals(scenario.add("ok"))) throw new AssertionError();
        if (scenario.recursive(3) != 3) throw new AssertionError();
        try {
            scenario.fail();
            throw new AssertionError("exception disappeared");
        } catch (IllegalStateException expected) {
            if (!"expected".equals(expected.getMessage())) throw new AssertionError("exception changed");
        }
        Thread one = new Thread(scenario::work, "worker-one");
        Thread two = new Thread(scenario::work, "worker-two");
        one.start(); two.start(); one.join(); two.join();
        System.out.println("APPLICATION_OK");
    }

    public int add(int a, int b) { return a + b; }
    public String add(String value) { return value; }
    public int recursive(int depth) { return depth == 0 ? 0 : 1 + recursive(depth - 1); }
    public void fail() { throw new IllegalStateException("expected"); }
    public void work() { for (int i = 0; i < 20; i++) add(i, 1); }
}
