package ai.wanaku.test.router;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import ai.wanaku.test.WanakuTestConstants;
import ai.wanaku.test.managers.ProcessManager;
import ai.wanaku.test.utils.HealthCheckUtils;
import ai.wanaku.test.utils.PortUtils;

import static org.awaitility.Awaitility.await;

/** Starts the server with a Makefile target of the Wanaku checkout, as a developer does. */
class MakeServerManager extends ProcessManager {
    /** The embedded pipeline has a fixed MCP port, and the Makefile has no option to change it. */
    static final int MCP_PORT = 8081;

    /** Cargo can link the server again before it starts. */
    private static final Duration BUILD_AND_START_TIMEOUT = Duration.ofMinutes(10);

    private static final Duration SERVER_EXIT_TIMEOUT = Duration.ofSeconds(20);

    private final Path checkout;
    private final String target;
    private final int managementPort = PortUtils.findAvailablePort();

    MakeServerManager(Path checkout, String target) {
        this.checkout = checkout;
        this.target = target;
        addEnvironmentVariable("DEV_MGMT_LISTEN", "127.0.0.1:" + managementPort);
    }

    String getBaseUrl() {
        return "http://127.0.0.1:" + managementPort;
    }

    @Override
    protected String getProcessName() {
        return "make-" + target;
    }

    @Override
    protected Path getExecutablePath() {
        return checkout.resolve("Makefile");
    }

    @Override
    protected List<String> buildCommand() {
        return List.of("make", target);
    }

    @Override
    protected List<String> getProcessArguments() {
        return List.of();
    }

    @Override
    protected void configureDataIsolation() {}

    @Override
    protected boolean performHealthCheck() {
        String healthUrl = getBaseUrl() + WanakuTestConstants.SERVER_HEALTH_PATH;
        await().atMost(BUILD_AND_START_TIMEOUT)
                .pollInterval(WanakuTestConstants.DEFAULT_HEALTH_CHECK_INTERVAL)
                .until(() -> !process.isAlive() || HealthCheckUtils.checkHealth(healthUrl));
        // The MCP listener binds after the management listener.
        return process.isAlive()
                && HealthCheckUtils.waitForPort("127.0.0.1", MCP_PORT, WanakuTestConstants.DEFAULT_TIMEOUT);
    }

    /** Stops the server together with make, and waits for it, because the next start needs the same MCP port. */
    @Override
    public void stop() {
        List<ProcessHandle> descendants =
                process == null ? List.of() : process.descendants().toList();
        descendants.forEach(ProcessHandle::destroy);
        super.stop();
        descendants.forEach(MakeServerManager::awaitExit);
    }

    private static void awaitExit(ProcessHandle handle) {
        try {
            handle.onExit().get(SERVER_EXIT_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            handle.destroyForcibly();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            handle.destroyForcibly();
        } catch (ExecutionException e) {
            throw new IllegalStateException("Cannot wait for process " + handle.pid(), e);
        }
    }
}
