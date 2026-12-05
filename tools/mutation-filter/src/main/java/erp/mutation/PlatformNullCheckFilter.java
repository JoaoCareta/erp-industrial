package erp.mutation;

import java.util.Collection;
import java.util.stream.Collectors;
import org.pitest.bytecode.analysis.ClassTree;
import org.pitest.mutationtest.build.InterceptorParameters;
import org.pitest.mutationtest.build.InterceptorType;
import org.pitest.mutationtest.build.MutationInterceptor;
import org.pitest.mutationtest.build.MutationInterceptorFactory;
import org.pitest.mutationtest.engine.Mutater;
import org.pitest.mutationtest.engine.MutationDetails;
import org.pitest.plugin.Feature;

/**
 * Removes one kind of equivalent mutant from the Pitest run (ADR 0007): the removal of
 * {@code Intrinsics.checkNotNullExpressionValue}, the null check the Kotlin compiler inserts after a call into Java code.
 * Nobody writes that check and no test can observe its absence. The filter matches the single mutated instruction, so
 * every other mutant on the same line still counts (unlike {@code avoidCallsTo}, which drops the whole line).
 */
public final class PlatformNullCheckFilter implements MutationInterceptorFactory, MutationInterceptor {
    private static final String CHECK = "removed call to kotlin/jvm/internal/Intrinsics::checkNotNullExpressionValue";

    @Override
    public String description() {
        return "Kotlin null checks on values returned by Java code";
    }

    @Override
    public Feature provides() {
        return Feature.named("FKTPLATFORMNULL").withOnByDefault(true).withDescription(description());
    }

    @Override
    public MutationInterceptor createInterceptor(InterceptorParameters params) {
        return this;
    }

    @Override
    public InterceptorType type() {
        return InterceptorType.FILTER;
    }

    @Override
    public void begin(ClassTree clazz) {
        // Stateless: the mutant description is enough.
    }

    @Override
    public Collection<MutationDetails> intercept(Collection<MutationDetails> mutations, Mutater mutater) {
        return mutations.stream().filter(m -> !m.getDescription().equals(CHECK)).collect(Collectors.toList());
    }

    @Override
    public void end() {
        // Nothing to release.
    }
}
