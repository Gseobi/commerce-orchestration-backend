package io.github.gseobi.commerce.orchestration.config;

/** Java 21 LTS baseline, including the November 2026 critical security update. */
public final class RuntimeBaseline {
    private RuntimeBaseline() {}

    public static void main(String[] args) {
        System.out.println("Runtime security check: " + Runtime.version());
        verify(Runtime.version());
    }

    public static void verify(Runtime.Version version) {
        if (version.feature() != 21 || version.pre().isPresent()
                || version.compareToIgnoreOptional(Runtime.Version.parse("21.0.13.1")) < 0) {
            throw new IllegalStateException("Use a patched Java 21 LTS runtime (21.0.13.1 or later)");
        }
    }
}
