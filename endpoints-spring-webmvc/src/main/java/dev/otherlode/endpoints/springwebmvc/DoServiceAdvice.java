package dev.otherlode.endpoints.springwebmvc;

import dev.otherlode.bootstrap.OtherlodeEndpoints;
import javax.servlet.DispatcherType;
import javax.servlet.http.HttpServletRequest;
import net.bytebuddy.asm.Advice;
import org.springframework.web.context.request.async.WebAsyncUtils;

/**
 * Runs around {@code DispatcherServlet.doService(HttpServletRequest, HttpServletResponse)} and opens
 * an {@link OtherlodeEndpoints.Dispatch} for it. Spring keeps one {@code WebAsyncManager} for every
 * dispatch of a request, and the request object itself can differ between them.
 */
public class DoServiceAdvice {
    private static final String MODULE = "spring-webmvc";

    // Advice inlines only this method's bytecode, so a helper call here would stay a real call that
    // the target loader cannot resolve. Keep the body flat.
    @Advice.OnMethodEnter(suppress = Throwable.class)
    public static OtherlodeEndpoints.Dispatch onEnter(@Advice.Argument(0) HttpServletRequest request) {
        try {
            return OtherlodeEndpoints.enterDispatch(
                    request.getAttribute(WebAsyncUtils.WEB_ASYNC_MANAGER_ATTRIBUTE),
                    request.getDispatcherType() == DispatcherType.ASYNC);
        } catch (Throwable t) {
            OtherlodeEndpoints.moduleFailed(MODULE, t);
            return null;
        }
    }

    @Advice.OnMethodExit(onThrowable = Throwable.class, suppress = Throwable.class)
    public static void onExit(
            @Advice.Enter OtherlodeEndpoints.Dispatch dispatch, @Advice.Argument(0) HttpServletRequest request) {
        if (dispatch == null) return;
        boolean suspended = false;
        try {
            suspended = request.isAsyncStarted();
        } catch (Throwable t) {
            OtherlodeEndpoints.moduleFailed(MODULE, t);
        }
        OtherlodeEndpoints.exitDispatch(dispatch, suspended);
    }
}
