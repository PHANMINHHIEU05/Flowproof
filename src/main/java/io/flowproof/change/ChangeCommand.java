package io.flowproof.change;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.logging.Logger;

public final class ChangeCommand {
    public static final String USAGE = "impact <module> [--base HEAD] [--snapshot <json>] | "
            + "snapshot <trace.jsonl> --id <id> --out <new.json> [--scenario <name>] | "
            + "behavior-diff <before> <after> [--before-id <id>] [--after-id <id>]";
    private static final Logger LOGGER = Logger.getLogger(ChangeCommand.class.getName());

    public static boolean supports(String name) { return Set.of("impact", "snapshot", "behavior-diff").contains(name); }

    public static int run(String[] args) throws IOException {
        boolean diff = args[0].equals("behavior-diff");
        int positional = diff ? 3 : 2;
        if (args.length < positional || (args.length - positional) % 2 != 0) throw new IllegalArgumentException(USAGE);
        var allowed = switch (args[0]) {
            case "impact" -> Set.of("--base", "--snapshot");
            case "snapshot" -> Set.of("--id", "--out", "--scenario");
            default -> Set.of("--before-id", "--after-id");
        };
        var options = new HashMap<String, String>();
        for (int i = positional; i < args.length; i += 2) {
            if (!allowed.contains(args[i]) || args[i + 1].isBlank() || options.putIfAbsent(args[i], args[i + 1]) != null)
                throw new IllegalArgumentException("Invalid or duplicate option: " + args[i]);
        }
        Path first = Path.of(args[1]);
        if (args[0].equals("impact")) {
            var snapshot = options.containsKey("--snapshot") ? BehaviorSnapshot.load(Path.of(options.get("--snapshot"))) : null;
            LOGGER.info(ImpactAnalysis.compare(first, options.getOrDefault("--base", "HEAD"), snapshot));
            return 0;
        }
        if (!diff) {
            if (!options.containsKey("--out") || !options.containsKey("--id")) throw new IllegalArgumentException(USAGE);
            var captured = BehaviorSnapshot.capture(first, id(options.get("--id")), options.get("--scenario"));
            captured.save(Path.of(options.get("--out")));
            LOGGER.info("Snapshot saved: " + options.get("--out") + " | entries=" + captured.order().size()
                    + " | " + (captured.complete() ? "COMPLETE" : "INCOMPLETE"));
            return captured.complete() ? 0 : 3;
        }
        var before = input(first, options.get("--before-id"));
        var after = input(Path.of(args[2]), options.get("--after-id"));
        LOGGER.info(BehaviorSnapshot.compare(before, after));
        return before.complete() && after.complete() ? 0 : 3;
    }

    private static BehaviorSnapshot input(Path path, String traceId) throws IOException {
        return traceId == null ? BehaviorSnapshot.load(path) : BehaviorSnapshot.capture(path, id(traceId), null);
    }

    private static long id(String value) {
        long id = Long.parseLong(value);
        if (id < 1) throw new IllegalArgumentException("Trace id must be positive");
        return id;
    }
}
