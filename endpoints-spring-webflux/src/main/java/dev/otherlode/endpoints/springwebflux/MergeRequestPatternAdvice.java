package dev.otherlode.endpoints.springwebflux;

import dev.otherlode.bootstrap.OtherlodeEndpoints;
import java.util.Map;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.implementation.bytecode.assign.Assigner;
import org.springframework.web.reactive.function.server.RouterFunctions;
import org.springframework.web.reactive.function.server.ServerRequest;
import org.springframework.web.util.pattern.PathPattern;

/**
 * Runs around {@code mergeAttributes(ServerRequest, Map, PathPattern)}, which puts the pattern already on a
 * request in front of the one its path matched. The method returns the attributes it wrote, or nothing when it
 * wrote the request's own.
 */
public class MergeRequestPatternAdvice {
    private static final String MODULE = "spring-webflux";

    // Advice inlines only this method's bytecode, so a helper call here would stay a real call that
    // the target loader cannot resolve. Keep the body flat.
    @Advice.OnMethodEnter(suppress = Throwable.class)
    public static Object onEnter(@Advice.Argument(0) ServerRequest request) {
        try {
            Object exchange;
            try {
                exchange = request.exchange().getAttributes();
            } catch (RuntimeException e) {
                // A ServerRequest built without an exchange, such as spring-test's MockServerRequest.
                return null;
            }
            if (!OtherlodeEndpoints.mergesEarlierPattern(exchange)) return null;
            return new Object[] {exchange, request.attributes().get(RouterFunctions.MATCHING_PATTERN_ATTRIBUTE)};
        } catch (Throwable t) {
            OtherlodeEndpoints.moduleFailed(MODULE, t);
            return null;
        }
    }

    @Advice.OnMethodExit(suppress = Throwable.class)
    public static void onExit(
            @Advice.Enter Object entered,
            @Advice.Argument(0) ServerRequest request,
            @Advice.Argument(2) PathPattern pattern,
            @Advice.Return(typing = Assigner.Typing.DYNAMIC)
                    Object written) {
        if (entered == null) return;
        try {
            Map<?, ?> attributes = written == null ? request.attributes() : (Map<?, ?>) written;
            OtherlodeEndpoints.patternsMerged(
                    ((Object[]) entered)[0],
                    ((Object[]) entered)[1],
                    pattern,
                    attributes.get(RouterFunctions.MATCHING_PATTERN_ATTRIBUTE));
        } catch (Throwable t) {
            OtherlodeEndpoints.moduleFailed(MODULE, t);
        }
    }
}
