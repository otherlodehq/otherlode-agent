package dev.otherlode.endpoints.springwebflux;

import dev.otherlode.bootstrap.OtherlodeEndpoints;
import java.util.Map;
import net.bytebuddy.asm.Advice;
import org.springframework.web.reactive.function.server.RouterFunctions;
import org.springframework.web.reactive.function.server.ServerRequest;
import org.springframework.web.util.pattern.PathPattern;

/**
 * Runs around {@code PathPatternPredicate.modifyAttributes(Map, ServerRequest, Map)}, which puts the pattern
 * already in the attributes in front of the predicate's own.
 */
public class ModifyAttributesAdvice {
    private static final String MODULE = "spring-webflux";

    // Advice inlines only this method's bytecode, so a helper call here would stay a real call that
    // the target loader cannot resolve. Keep the body flat.
    @Advice.OnMethodEnter(suppress = Throwable.class)
    public static Object onEnter(
            @Advice.Argument(0) Map<String, Object> attributes, @Advice.Argument(1) ServerRequest request) {
        try {
            Object exchange;
            try {
                exchange = request.exchange().getAttributes();
            } catch (RuntimeException e) {
                // A ServerRequest built without an exchange, such as spring-test's MockServerRequest.
                return null;
            }
            if (!OtherlodeEndpoints.mergesEarlierPattern(exchange)) return null;
            return new Object[] {exchange, attributes.get(RouterFunctions.MATCHING_PATTERN_ATTRIBUTE)};
        } catch (Throwable t) {
            OtherlodeEndpoints.moduleFailed(MODULE, t);
            return null;
        }
    }

    @Advice.OnMethodExit(suppress = Throwable.class)
    public static void onExit(
            @Advice.Enter Object entered,
            @Advice.Argument(0) Map<String, Object> attributes,
            @Advice.FieldValue("pattern") PathPattern pattern) {
        if (entered == null) return;
        try {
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
