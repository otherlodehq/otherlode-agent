package dev.otherlode.endpoints.springwebflux;

import dev.otherlode.bootstrap.OtherlodeEndpoints;
import java.util.List;
import java.util.Map;
import net.bytebuddy.asm.Advice;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpMethod;
import org.springframework.http.server.PathContainer;
import org.springframework.web.cors.reactive.CorsUtils;
import org.springframework.web.reactive.HandlerMapping;
import org.springframework.web.reactive.function.server.RouterFunctions;
import org.springframework.web.reactive.function.server.ServerRequest;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;
import reactor.core.publisher.Mono;

/**
 * Runs on exit from {@code PathResourceLookupFunction.apply(ServerRequest)}, the lookup
 * function behind {@code RouterFunctions.resources(pattern, location)}. A resource is found only
 * when the returned {@code Mono<Resource>} emits, so the advice replaces the Mono with {@code
 * mono.doOnNext(consumer)}, where {@link OtherlodeEndpoints#resourceEmitted} builds the consumer.
 * The woven method behaves as the unwoven one apart from counting, and the consumer never throws.
 *
 * <p>On each emitted resource the consumer marks the request's exchange and then passes on the
 * endpoint. A router served without {@code DispatcherHandler} sets {@code
 * RouterFunctions.REQUEST_ATTRIBUTE} before the lookup and no best matching handler, and the
 * consumer counts for it. The mark stops {@link SetAttributesAdvice} from counting the request under
 * the nest's path. A preflight and a verb the resource handler refuses count nothing.
 *
 * <p>The key, {@code List.of("fnres", lookupFunction, nestPattern, verb)}, matches the walk's, and
 * the registry holds the lookup function weakly. The consumer records an endpoint the walk did not
 * declare as discovered when the Mono emits, so a lookup that finds nothing creates none.
 */
public class ResourceLookupAdvice {
    private static final String MODULE = "spring-webflux";
    private static final String RESOURCE_KEY = "fnres";

    // Advice inlines only this method's bytecode, so a helper call here would stay a real call that
    // the target loader cannot resolve. Keep the body flat.
    @Advice.OnMethodExit(suppress = Throwable.class)
    public static void onExit(
            @Advice.This Object lookupFunction,
            @Advice.FieldValue("pattern") PathPattern pattern,
            @Advice.Argument(0) ServerRequest request,
            @Advice.Return(readOnly = false) Mono<Resource> result) {
        try {
            if (result == null || result == Mono.<Resource>empty() || OtherlodeEndpoints.isDisabled(MODULE)) return;
            Object exchange;
            try {
                exchange = request.exchange();
            } catch (RuntimeException e) {
                // A ServerRequest built without an exchange, such as spring-test's MockServerRequest.
                exchange = null;
            }
            if (exchange == null) return;

            HttpMethod httpMethod = request.method();
            String verb = httpMethod == null ? null : httpMethod.name();
            boolean counted =
                    verb != null
                            && ("GET".equals(verb) || "HEAD".equals(verb) || "OPTIONS".equals(verb))
                            && !CorsUtils.isPreFlightRequest(((ServerWebExchange) exchange).getRequest());

            Map<String, Object> attributes = ((ServerWebExchange) exchange).getAttributes();
            Object key = null;
            Object entry = null;
            String template = null;
            if (counted) {
                Object nest = request.attributes().get(RouterFunctions.MATCHING_PATTERN_ATTRIBUTE);
                String nestPattern = "";
                if (nest instanceof PathPattern) {
                    nestPattern = ((PathPattern) nest).getPatternString();
                } else if (nest instanceof String) {
                    nestPattern = (String) nest;
                }
                String matchedPattern = nestPattern;
                if (nest != null) {
                    Object earlier = OtherlodeEndpoints.earlierPattern(attributes);
                    if (earlier == nest) {
                        nestPattern = "";
                    } else if (earlier instanceof PathPattern) {
                        PathContainer path = ((ServerWebExchange) exchange).getRequest().getPath().pathWithinApplication();
                        int bestFit = -1;
                        for (String candidate :
                                OtherlodeEndpoints.patternsBeforeMerge(((PathPattern) earlier).getPatternString(), nestPattern)) {
                            int fit = 0;
                            try {
                                PathPattern parsed = new PathPatternParser().parse(candidate);
                                if (parsed.matchStartOfPath(path) != null) fit += 2;
                                if (((PathPattern) earlier).combine(parsed).getPatternString().equals(matchedPattern)) fit++;
                            } catch (RuntimeException e) {
                                // Spring refuses to parse or combine some patterns, and one it refuses did not match.
                            }
                            if (fit > bestFit) {
                                bestFit = fit;
                                nestPattern = candidate;
                            }
                        }
                    }
                }

                key = List.of(RESOURCE_KEY, lookupFunction, nestPattern, verb);
                entry = OtherlodeEndpoints.lookup(MODULE, key);
                if (entry == null) {
                    template = nestPattern + pattern.getPatternString();
                    if (nest instanceof PathPattern && nestPattern.equals(matchedPattern)) {
                        try {
                            template = ((PathPattern) nest).combine(pattern).getPatternString();
                        } catch (RuntimeException e) {
                            // PathPattern.combine refuses some pairs, such as "/**" with "/**".
                        }
                    }
                }
            }

            boolean withoutDispatcher = attributes.containsKey(RouterFunctions.REQUEST_ATTRIBUTE)
                    && !attributes.containsKey(HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE);
            Object dispatched = withoutDispatcher ? null : attributes;
            result = result.doOnNext(
                    OtherlodeEndpoints.resourceEmitted(MODULE, exchange, dispatched, entry, key, verb, template));
        } catch (Throwable t) {
            OtherlodeEndpoints.moduleFailed(MODULE, t);
        }
    }
}
