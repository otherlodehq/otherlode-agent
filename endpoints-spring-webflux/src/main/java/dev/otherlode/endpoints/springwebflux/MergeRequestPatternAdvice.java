package dev.otherlode.endpoints.springwebflux;

import dev.otherlode.bootstrap.OtherlodeEndpoints;
import java.util.Map;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.implementation.bytecode.assign.Assigner;
import org.springframework.web.reactive.function.server.ServerRequest;
import org.springframework.web.util.pattern.PathPattern;

/**
 * Runs on exit from {@code mergeAttributes(ServerRequest, Map, PathPattern)}, which puts the pattern already on a
 * request in front of the one its path matched. The method returns the attributes it wrote, or nothing when it
 * wrote the request's own.
 */
public class MergeRequestPatternAdvice {
    private static final String MODULE = "spring-webflux";

    // Advice inlines only this method's bytecode, so a helper call here would stay a real call that
    // the target loader cannot resolve. Keep the body flat.
    @Advice.OnMethodExit(suppress = Throwable.class)
    @SuppressWarnings("unchecked")
    public static void onExit(
            @Advice.Argument(0) ServerRequest request,
            @Advice.Argument(2) PathPattern pattern,
            @Advice.Return(typing = Assigner.Typing.DYNAMIC) Object written) {
        try {
            Object exchange;
            try {
                exchange = request.exchange().getAttributes();
            } catch (RuntimeException e) {
                // A ServerRequest built without an exchange, such as spring-test's MockServerRequest.
                return;
            }
            Map<String, Object> before = request.attributes();
            Map<String, Object> attributes = written == null ? before : (Map<String, Object>) written;
            OtherlodeEndpoints.patternMatched(exchange, before, attributes, pattern);
        } catch (Throwable t) {
            OtherlodeEndpoints.moduleFailed(MODULE, t);
        }
    }
}
