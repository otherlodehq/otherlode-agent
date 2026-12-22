package dev.otherlode.endpoints.springwebflux;

import dev.otherlode.bootstrap.OtherlodeEndpoints;
import java.util.Map;
import net.bytebuddy.asm.Advice;
import org.springframework.web.reactive.function.server.ServerRequest;
import org.springframework.web.util.pattern.PathPattern;

/**
 * Runs on exit from {@code PathPatternPredicate.modifyAttributes(Map, ServerRequest, Map)}, which puts the pattern
 * already in the attributes in front of the predicate's own.
 */
public class ModifyAttributesAdvice {
    private static final String MODULE = "spring-webflux";

    // Advice inlines only this method's bytecode, so a helper call here would stay a real call that
    // the target loader cannot resolve. Keep the body flat.
    @Advice.OnMethodExit(suppress = Throwable.class)
    public static void onExit(
            @Advice.Argument(0) Map<String, Object> attributes,
            @Advice.Argument(1) ServerRequest request,
            @Advice.FieldValue("pattern") PathPattern pattern) {
        try {
            Object exchange;
            try {
                exchange = request.exchange().getAttributes();
            } catch (RuntimeException e) {
                // A ServerRequest built without an exchange, such as spring-test's MockServerRequest.
                return;
            }
            OtherlodeEndpoints.patternMatched(exchange, attributes, attributes, pattern);
        } catch (Throwable t) {
            OtherlodeEndpoints.moduleFailed(MODULE, t);
        }
    }
}
