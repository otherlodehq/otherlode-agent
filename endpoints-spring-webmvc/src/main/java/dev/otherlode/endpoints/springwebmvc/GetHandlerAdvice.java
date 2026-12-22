package dev.otherlode.endpoints.springwebmvc;

import dev.otherlode.bootstrap.OtherlodeEndpoints;
import net.bytebuddy.asm.Advice;

/**
 * Runs around {@code DispatcherServlet.getHandler(HttpServletRequest)}, where the dispatcher settles
 * on the handler of a request. The route its lookup matched counts when it returns one.
 */
public class GetHandlerAdvice {
    @Advice.OnMethodEnter(suppress = Throwable.class)
    public static void onEnter() {
        OtherlodeEndpoints.choosingHandler();
    }

    @Advice.OnMethodExit(suppress = Throwable.class)
    public static void onExit(@Advice.Return Object handler) {
        OtherlodeEndpoints.handlerChosen(handler != null);
    }
}
