package dev.otherlode.endpoints.springwebmvc;

import dev.otherlode.bootstrap.OtherlodeEndpoints;
import java.util.Iterator;
import java.util.List;
import javax.servlet.http.HttpServletRequest;
import net.bytebuddy.asm.Advice;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.condition.PathPatternsRequestCondition;
import org.springframework.web.servlet.mvc.condition.PatternsRequestCondition;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;

/**
 * Runs on entry to {@code RequestMappingInfoHandlerMapping.handleMatch(RequestMappingInfo, String,
 * HttpServletRequest)}, and passes the route it matched to {@link OtherlodeEndpoints#routeMatched}.
 * A lookup the dispatcher did not make, and a CORS preflight, pass nothing.
 *
 * <p>The advice compiles against the {@code javax} servlet types, and the module binds it to the
 * {@code jakarta} ones by prefix.
 *
 * <p>Spring builds the {@link RequestMappingInfo} per request, so the advice rebuilds the key by
 * value as {@code List.of(pattern, verb)}, the key {@link RegisterHandlerMethodAdvice} registers.
 */
public class HandleMatchAdvice {
    private static final String MODULE = "spring-webmvc";

    // Advice inlines only this method's bytecode, so a helper call here would stay a real call that
    // the target loader cannot resolve. Keep the body flat.
    @Advice.OnMethodEnter(suppress = Throwable.class)
    public static void onEnter(
            @Advice.Argument(0) RequestMappingInfo info,
            @Advice.Argument(2) HttpServletRequest request) {
        try {
            if (!OtherlodeEndpoints.isChoosingHandler()
                    || ("OPTIONS".equals(request.getMethod())
                            && request.getHeader("Origin") != null
                            && request.getHeader("Access-Control-Request-Method") != null)) {
                return;
            }

            // The best match comes first in the condition's own sorted set. getPatternValues()
            // copies the parsed patterns into a HashSet, which loses that order.
            String pattern;
            PathPatternsRequestCondition parsed = info.getPathPatternsCondition();
            if (parsed != null) {
                pattern = parsed.getFirstPattern().getPatternString();
            } else {
                PatternsRequestCondition legacy = info.getPatternsCondition();
                if (legacy == null) return;
                Iterator<String> patterns = legacy.getPatterns().iterator();
                if (!patterns.hasNext()) return;
                pattern = patterns.next();
            }

            String verb = "*";
            Iterator<RequestMethod> methods = info.getMethodsCondition().getMethods().iterator();
            if (methods.hasNext()) verb = methods.next().name();

            List<String> key = List.of(pattern, verb);
            Object entry = OtherlodeEndpoints.lookup(MODULE, key);
            if (entry == null) {
                entry = OtherlodeEndpoints.recordDispatch(MODULE, key, verb, pattern, null, null);
            }
            OtherlodeEndpoints.routeMatched(entry);
        } catch (Throwable t) {
            OtherlodeEndpoints.moduleFailed(MODULE, t);
        }
    }
}
