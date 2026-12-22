package dev.otherlode.endpoints.springwebflux;

import dev.otherlode.bootstrap.OtherlodeEndpoints;
import java.util.Map;
import net.bytebuddy.asm.Advice;
import org.springframework.web.reactive.function.server.RouterFunctions;
import org.springframework.web.server.ServerWebExchange;

/**
 * Runs on entry to {@code DispatcherHandler.handle(ServerWebExchange)}. The attribute map stands for
 * the exchange, since a decorated exchange shares it. A functional route a filter looked up has left
 * its pattern there, and Spring puts it in front of the pattern the dispatcher's own lookup matches.
 */
public class DispatchAdvice {
    private static final String MODULE = "spring-webflux";

    // Advice inlines only this method's bytecode, so a helper call here would stay a real call that
    // the target loader cannot resolve. Keep the body flat.
    @Advice.OnMethodEnter(suppress = Throwable.class)
    public static void onEnter(@Advice.Argument(0) ServerWebExchange exchange) {
        try {
            Map<String, Object> attributes = exchange.getAttributes();
            OtherlodeEndpoints.exchangeDispatched(
                    attributes, attributes.get(RouterFunctions.MATCHING_PATTERN_ATTRIBUTE) != null);
        } catch (Throwable t) {
            OtherlodeEndpoints.moduleFailed(MODULE, t);
        }
    }
}
