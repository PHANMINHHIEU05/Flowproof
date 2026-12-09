package io.flowproof.agent;

import net.bytebuddy.agent.builder.AgentBuilder;
import net.bytebuddy.asm.Advice;
import java.lang.instrument.Instrumentation;
import java.util.logging.Logger;
import static net.bytebuddy.matcher.ElementMatchers.*;

public final class FlowProofAgent {
    public static void premain(String args, Instrumentation instrumentation) {
        Logger logger = Logger.getLogger(FlowProofAgent.class.getName());
        try {
            AgentOptions options = AgentOptions.parse(args);
            TraceRecorder.start(options);
            new AgentBuilder.Default()
                    .disableClassFormatChanges()
                    .ignore(nameStartsWith("io.flowproof.agent.").or(nameStartsWith("net.bytebuddy.")))
                    .with(new AgentBuilder.Listener.Adapter() {
                        @Override public void onError(String name, ClassLoader loader,
                                net.bytebuddy.utility.JavaModule module, boolean loaded, Throwable failure) {
                            TraceRecorder.transformationError();
                            logger.warning("Cannot instrument " + name + ": " + failure);
                        }
                    })
                    .type(nameStartsWith(options.include + "."))
                    .transform((builder, type, loader, module, domain) -> {
                        var traced = builder.visit(
                            Advice.to(MethodAdvice.class).on(isMethod().and(not(isAbstract())).and(not(isNative()))
                                    .and(not(isSynthetic())).and(not(isBridge()))));
                        return options.branches ? traced.visit(BranchVisitor.create()) : traced;
                    })
                    .installOn(instrumentation);
            logger.info("FlowProof recording " + options.include + " -> " + options.output);
        } catch (Exception failure) {
            // Agent cấu hình sai không ngăn ứng dụng khởi động.
            TraceRecorder.transformationError();
            logger.severe("FlowProof disabled: " + failure);
        }
    }
}
