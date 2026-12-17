package io.github.rayyu999.gridtray;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Desktop self-check for UpdateChecker version ordering and prerelease filtering. */
public final class UpdateCheckerTest {
    private static int checks;
    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError("FAILED: " + what);
    }
    private static UpdateChecker.Release r(String v, boolean pre) {
        return new UpdateChecker.Release(v, "Release " + v, "https://example.invalid/" + v, pre, "2026-01-01T00:00:00Z");
    }

    public static void main(String[] args) {
        check(UpdateChecker.compareVersions("0.1.0", "0.1.0") == 0, "equal");
        check(UpdateChecker.compareVersions("v0.1.0", "0.1.0") == 0, "v prefix");
        check(UpdateChecker.compareVersions("0.2.0", "0.1.9") > 0, "minor");
        check(UpdateChecker.compareVersions("0.1.10", "0.1.9") > 0, "numeric parts");
        check(UpdateChecker.compareVersions("1.0", "1.0.0") == 0, "missing patch");
        check(UpdateChecker.compareVersions("0.1.1", "0.1.0-alpha.9") > 0, "stable > older prerelease");
        check(UpdateChecker.compareVersions("0.1.0", "0.1.0-alpha.8") > 0, "stable > same prerelease");
        check(UpdateChecker.compareVersions("0.1.0-alpha.8", "0.1.0-alpha.10") < 0, "prerelease numeric");
        check(UpdateChecker.compareVersions("0.1.0-beta.1", "0.1.0-alpha.99") > 0, "beta > alpha");
        check(UpdateChecker.compareVersions("0.1.0-rc.1", "0.1.0-beta.1") > 0, "rc > beta");
        check(UpdateChecker.compareVersions("0.1.0-alpha", "0.1.0-alpha.1") < 0, "shorter prerelease lower");
        check(UpdateChecker.compareVersions("0.1.0+build1", "0.1.0+build2") == 0, "build metadata ignored");

        check(UpdateChecker.isPrereleaseTag("v0.1.0-alpha.8"), "alpha tagged prerelease");
        check(!UpdateChecker.isPrereleaseTag("v0.1.0"), "stable tag");
        check(!UpdateChecker.isPrereleaseTag("v0.1.0+build-1"), "hyphen in build metadata");

        List<UpdateChecker.Release> all = Arrays.asList(r("v0.1.0-alpha.8", true), r("v0.1.0-alpha.10", true), r("v0.1.0", false));
        check(UpdateChecker.pickLatest(all, true).version.equals("v0.1.0"), "latest with prereleases is stable once it outranks");
        check(UpdateChecker.pickLatest(all, false).version.equals("v0.1.0"), "pick stable only");
        List<UpdateChecker.Release> preOnly = Arrays.asList(r("v0.1.0-alpha.8", true), r("v0.1.0-alpha.9", false)); // tag suffix still marks prerelease
        check(UpdateChecker.pickLatest(preOnly, false) == null, "no stable among prerelease tags");
        check(UpdateChecker.pickLatest(preOnly, true).version.equals("v0.1.0-alpha.9"), "pick latest prerelease");
        check(UpdateChecker.pickLatest(Collections.<UpdateChecker.Release>emptyList(), true) == null, "empty list");

        System.out.println("UpdateCheckerTest OK (" + checks + " checks)");
    }
}
