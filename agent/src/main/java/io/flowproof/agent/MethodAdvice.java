package io.flowproof.agent;

import net.bytebuddy.asm.Advice;

public final class MethodAdvice {
    @Advice.OnMethodEnter(suppress = Throwable.class)
    public static TraceRecorder.Frame enter(@Advice.Origin("#t") String owner,
                                             @Advice.Origin("#m") String method,
                                             @Advice.Origin("#d") String descriptor) {
        try {
            return TraceRecorder.enter(owner, method, descriptor);
        } catch (Throwable telemetryFailure) {
            TraceRecorder.transformationError();
            return null;
        }
    }

    @Advice.OnMethodExit(onThrowable = Throwable.class, suppress = Throwable.class)
    public static void exit(@Advice.Enter TraceRecorder.Frame frame, @Advice.Thrown Throwable thrown) {
        try {
            TraceRecorder.exit(frame, thrown);
        } catch (Throwable telemetryFailure) {
            TraceRecorder.transformationError();
        }
    }
}
