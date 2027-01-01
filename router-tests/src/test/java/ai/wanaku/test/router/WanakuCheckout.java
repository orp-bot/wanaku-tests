package ai.wanaku.test.router;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ai.wanaku.test.config.TestConfiguration;

import static org.assertj.core.api.Assumptions.assumeThat;

/** Locates the Wanaku source checkout that built the server binary, for the tests of its Makefile. */
final class WanakuCheckout {
    private static final Logger LOG = LoggerFactory.getLogger(WanakuCheckout.class);

    private WanakuCheckout() {}

    /**
     * Returns the checkout root ({@code <root>/target/<profile>/wanaku-server}). Skips the calling test when there is
     * no checkout, or when its Makefile predates the development targets of wanaku-ai/wanaku#2461.
     */
    static Path requireWithDevTargets() throws IOException {
        Path binary = TestConfiguration.fromSystemProperties().getServerBinaryPath();
        Path makefile = binary == null
                ? null
                : binary.toAbsolutePath()
                        .normalize()
                        .resolve("../../../Makefile")
                        .normalize();
        boolean supported =
                makefile != null && Files.isRegularFile(makefile) && declaresDevTargets(Files.readAllLines(makefile));
        if (!supported) {
            LOG.warn("Skipping Makefile checks: no Makefile with development targets at {}", makefile);
        }
        assumeThat(supported)
                .as("A Wanaku checkout with the Makefile development targets is required")
                .isTrue();
        requireCommand("make", "--version");
        return makefile.getParent();
    }

    static void requireCommand(String... command) {
        boolean available = succeeds(command);
        if (!available) {
            LOG.warn("Skipping Makefile checks: '{}' does not run", String.join(" ", command));
        }
        assumeThat(available).as("'%s' must run", String.join(" ", command)).isTrue();
    }

    private static boolean declaresDevTargets(List<String> makefile) {
        return makefile.stream().anyMatch(line -> line.startsWith("run-minimal:"));
    }

    private static boolean succeeds(String... command) {
        try {
            Process process = new ProcessBuilder(command)
                    .redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .start();
            if (!process.waitFor(30, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return false;
            }
            return process.exitValue() == 0;
        } catch (IOException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
