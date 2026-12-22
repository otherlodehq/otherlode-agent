package dev.otherlode.endpoints.springwebflux;

import dev.otherlode.bootstrap.OtherlodeEndpoints;
import java.util.List;
import net.bytebuddy.asm.Advice;
import org.springframework.http.HttpMethod;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.web.cors.reactive.CorsUtils;
import org.springframework.util.ClassUtils;
import org.springframework.web.reactive.HandlerMapping;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.util.pattern.PathPattern;

/**
 * Runs on exit from {@code AbstractUrlHandlerMapping.lookupHandler(PathContainer,
 * ServerWebExchange)}, the lookup shared by every URL-mapped handler mapping. The advice passes the
 * route to {@link OtherlodeEndpoints#exchangeMatched}. A CORS preflight passes nothing.
 *
 * <p>A miss means a handler this module did not see register, and the advice records the dispatch.
 */
public class LookupHandlerAdvice {
    private static final String MODULE = "spring-webflux";

    // Advice inlines only this method's bytecode, so a helper call here would stay a real call that
    // the target loader cannot resolve. Keep the body flat.
    @Advice.OnMethodExit(suppress = Throwable.class)
    public static void onExit(
            @Advice.Argument(1) ServerWebExchange exchange,
            @Advice.Return Object handler) {
        try {
            if (handler == null) return;
            ServerHttpRequest request = exchange.getRequest();
            HttpMethod requestMethod = request.getMethod();
            if (CorsUtils.isPreFlightRequest(request) || !OtherlodeEndpoints.isExchangeDispatched(exchange.getAttributes())) return;

            Object best = exchange.getAttributes().get(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
            if (!(best instanceof PathPattern)) return;
            String pattern = ((PathPattern) best).getPatternString();

            List<String> key = List.of(pattern, "*");
            Object entry = OtherlodeEndpoints.lookup(MODULE, key);
            if (entry == null) {
                String handlerClassName = ClassUtils.getUserClass(handler.getClass()).getName();
                entry = OtherlodeEndpoints.recordDispatch(MODULE, key, "*", pattern, null, handlerClassName);
            }
            OtherlodeEndpoints.exchangeMatched(exchange.getAttributes(), entry);
        } catch (Throwable t) {
            OtherlodeEndpoints.moduleFailed(MODULE, t);
        }
    }
}
