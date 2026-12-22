package dev.otherlode.endpoints.springwebflux;

import dev.otherlode.bootstrap.OtherlodeEndpoints;
import net.bytebuddy.asm.Advice;
import org.springframework.web.util.pattern.PathPattern;

/**
 * Runs on exit from {@code RequestPredicates.mergePatterns(PathPattern, PathPattern)}, which puts the pattern
 * already on a request in front of the one a predicate matched. That can be the pattern of a nest, or one a
 * lookup before the dispatcher's left behind.
 */
public class MergePatternsAdvice {
    private static final String MODULE = "spring-webflux";

    // Advice inlines only this method's bytecode, so a helper call here would stay a real call that
    // the target loader cannot resolve. Keep the body flat.
    @Advice.OnMethodExit(suppress = Throwable.class)
    public static void onExit(
            @Advice.Argument(0) PathPattern front,
            @Advice.Argument(1) PathPattern pattern,
            @Advice.Return PathPattern merged) {
        try {
            if (front == null || merged == front || merged == pattern) return;
            OtherlodeEndpoints.patternsMerged(front, front.getPatternString(), pattern.getPatternString(), merged);
        } catch (Throwable t) {
            OtherlodeEndpoints.moduleFailed(MODULE, t);
        }
    }
}
