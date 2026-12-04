package io.flowproof;

import io.flowproof.analysis.ProjectAnalyzer;
import java.io.IOException;
import java.nio.file.Path;
import java.util.logging.Logger;

public class Main {
    private static final Logger LOGGER = Logger.getLogger(Main.class.getName());

    public static void main(String[] args) throws IOException {
        if (args.length != 1) {
            LOGGER.warning("Cần truyền một đối số là đường dẫn đến project.");
            System.exit(2);
        }
        var report = new ProjectAnalyzer().analyze(Path.of(args[0]));
        report.types.forEach(t -> LOGGER.info(t.kind() + " " + t.name() + " " + t.location()
                + " annotations=" + t.annotations() + " parents=" + t.parents() + " fields=" + t.fields()));
        report.methods.forEach(m -> LOGGER.info("METHOD " + m.signature() + " : " + m.returnType()
                + " " + m.location() + " " + m.annotations()));
        report.endpoints.forEach(e -> LOGGER.info(e.verb() + " " + e.path() + " -> " + e.handler()));
        report.calls.forEach(c -> LOGGER.info("CALL " + c.caller() + " -> "
                + (c.resolved() ? c.target() : "unresolved: " + c.expression()) + " " + c.location()));
        report.diagnostics.forEach(LOGGER::warning);
        LOGGER.info("Types=" + report.types.size() + ", methods=" + report.methods.size()
                + ", endpoints=" + report.endpoints.size() + ", calls=" + report.calls.size());
    }
}
