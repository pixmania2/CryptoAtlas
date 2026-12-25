package io.cryptoatlas.fix;

import io.cryptoatlas.core.algorithm.Verdict;
import io.cryptoatlas.core.model.CodeContext;
import io.cryptoatlas.core.model.Finding;

import java.util.List;
import java.util.Optional;

/** Every recipe that can change files by itself. */
final class Recipes {

    static final List<Recipe> ALL = List.of(
            new DigestRecipe(DigestRecipe.Library.JAVA), new DigestRecipe(DigestRecipe.Library.CODEC),
            new DigestRecipe(DigestRecipe.Library.GUAVA), new DigestRecipe(DigestRecipe.Library.BOUNCY_CASTLE),
            new KeySizeRecipe(false), new KeySizeRecipe(true), new EcbRecipe(),
            new TlsRecipe(TlsRecipe.Kind.CONTEXT), new TlsRecipe(TlsRecipe.Kind.PROTOCOLS), new TlsRecipe(TlsRecipe.Kind.SETTINGS),
            new TlsRecipe(TlsRecipe.Kind.GROUPS),
            new NginxRecipe(NginxRecipe.Kind.PROTOCOLS), new NginxRecipe(NginxRecipe.Kind.CIPHERS), new NginxRecipe(NginxRecipe.Kind.CURVE),
            new SshRecipe());

    private Recipes() {
    }

    static Optional<Recipe> forFinding(Finding f) {
        return needsChange(f) && f.location().line() > 0 && !f.location().path().contains("!/") ? ALL.stream().filter(r -> r.covers(f)).findFirst() : Optional.empty();
    }

    static boolean needsChange(Finding f) {
        return f.context() == CodeContext.PRODUCTION && f.algorithm().verdict() != Verdict.OK;
    }
}
